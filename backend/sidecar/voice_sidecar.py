"""本地语音 sidecar：SenseVoice ASR + CosyVoice / Sherpa-ONNX TTS。

设计目标：
- 主后端保持 Python 3.13，不把 CosyVoice / torch / sherpa-onnx 的版本冲突带进主进程；
- sidecar 独立跑在 Python 3.12（sherpa-onnx 有 cp312 轮子；CosyVoice 官方仍建议 3.10）；
- TTS 优先 CosyVoice（若已安装），否则用轻量 sherpa-onnx VITS（MeloTTS 中文）；
- 没装模型时 /health 明确报告，主服务自动回退到本地 SenseVoice / Edge TTS。

接口（与 backend/app/services/voice_service.py 的客户端约定一致）：
- GET  /health -> {"ok": bool, "asr": bool, "tts": bool, ...}
- POST /asr    body=16kHz/16bit/单声道 PCM -> {"text": "..."}
- POST /tts    {"text": "...", "voice": "..."} -> audio/octet-stream（16kHz/16bit PCM）
"""
from __future__ import annotations

import os
import re
import threading
from pathlib import Path

import numpy as np
from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.responses import Response
from pydantic import BaseModel

APP_ROOT = Path(__file__).resolve().parent
# 优先找 sidecar/models，其次复用主后端已有的 backend/models/sense-voice
_DEFAULT_SENSE_DIR = APP_ROOT / "models" / "sense-voice"
if not _DEFAULT_SENSE_DIR.is_dir():
    _DEFAULT_SENSE_DIR = APP_ROOT.parent / "models" / "sense-voice"
SENSEVOICE_MODEL_DIR = Path(os.getenv("SENSEVOICE_MODEL_DIR", str(_DEFAULT_SENSE_DIR)))
COSYVOICE_MODEL_DIR = Path(os.getenv("COSYVOICE_MODEL_DIR", APP_ROOT / "models" / "cosyvoice"))
SHERPA_TTS_MODEL_DIR = Path(os.getenv(
    "SHERPA_TTS_MODEL_DIR",
    str(APP_ROOT / "models" / "vits-melo-tts-zh_en"),
))
COSYVOICE_VOICE = os.getenv("COSYVOICE_VOICE", "中文女")
COSYVOICE_SAMPLE_RATE = int(os.getenv("COSYVOICE_SAMPLE_RATE", "22050"))
SHERPA_TTS_SPEAKER_ID = int(os.getenv("SHERPA_TTS_SPEAKER_ID", "0"))
SIDECAR_TOKEN = os.getenv("VOICE_SIDECAR_TOKEN", "").strip()
TARGET_SAMPLE_RATE = 16000

app = FastAPI(title="SmartCampus Voice Sidecar", version="1.1.0")

_asr_engine = None
_asr_error: str | None = None
_asr_lock = threading.Lock()

_tts_engine = None
_tts_backend = ""  # cosyvoice | sherpa
_tts_error: str | None = None
_tts_lock = threading.Lock()


def _check_token(authorization: str | None) -> None:
    if not SIDECAR_TOKEN:
        return
    if authorization != f"Bearer {SIDECAR_TOKEN}":
        raise HTTPException(status_code=401, detail="invalid sidecar token")


def _load_asr():
    global _asr_engine, _asr_error
    if _asr_engine is not None:
        return _asr_engine
    with _asr_lock:
        if _asr_engine is not None:
            return _asr_engine
        model_path = SENSEVOICE_MODEL_DIR / "model.int8.onnx"
        tokens_path = SENSEVOICE_MODEL_DIR / "tokens.txt"
        if not model_path.is_file() or not tokens_path.is_file():
            _asr_error = f"SenseVoice model missing: {SENSEVOICE_MODEL_DIR}"
            return None
        try:
            import sherpa_onnx

            _asr_engine = sherpa_onnx.OfflineRecognizer.from_sense_voice(
                model=str(model_path),
                tokens=str(tokens_path),
                num_threads=2,
                use_itn=True,
                language="zh",
                debug=False,
            )
            _asr_error = None
            return _asr_engine
        except Exception as exc:  # pragma: no cover - 依赖/模型环境相关
            _asr_error = f"{type(exc).__name__}: {exc}"
            return None


def _load_sherpa_tts():
    """轻量本地 TTS：sherpa-onnx VITS（MeloTTS 中文，约 180MB，CPU 可跑）。"""
    base = SHERPA_TTS_MODEL_DIR
    model_path = base / "model.onnx"
    if not model_path.is_file():
        model_path = base / "model.int8.onnx"
    tokens_path = base / "tokens.txt"
    lexicon_path = base / "lexicon.txt"
    if not model_path.is_file() or not tokens_path.is_file():
        return None
    try:
        import sherpa_onnx

        vits = sherpa_onnx.OfflineTtsVitsModelConfig(
            model=str(model_path),
            lexicon=str(lexicon_path) if lexicon_path.is_file() else "",
            tokens=str(tokens_path),
            dict_dir=str(base / "dict") if (base / "dict").is_dir() else "",
        )
        rule_fsts = ",".join(
            str(base / name)
            for name in ("phone.fst", "date.fst", "number.fst")
            if (base / name).is_file()
        )
        config = sherpa_onnx.OfflineTtsConfig(
            model=sherpa_onnx.OfflineTtsModelConfig(vits=vits, num_threads=2),
            rule_fsts=rule_fsts,
            max_num_sentences=1,
        )
        if not config.validate():
            raise RuntimeError("sherpa-onnx TTS config invalid")
        return sherpa_onnx.OfflineTts(config)
    except Exception as exc:  # pragma: no cover - 依赖/模型环境相关
        global _tts_error
        _tts_error = f"sherpa-tts {type(exc).__name__}: {exc}"
        return None


def _load_tts():
    global _tts_engine, _tts_backend, _tts_error
    if _tts_engine is not None:
        return _tts_engine
    with _tts_lock:
        if _tts_engine is not None:
            return _tts_engine
        # 1) CosyVoice：音质最好，但依赖 torch，通常需要独立 3.10 环境
        if COSYVOICE_MODEL_DIR.is_dir():
            try:
                from cosyvoice.cli.cosyvoice import CosyVoice, CosyVoice2

                try:
                    engine = CosyVoice2(str(COSYVOICE_MODEL_DIR))
                except Exception:
                    engine = CosyVoice(str(COSYVOICE_MODEL_DIR))
                _tts_engine = engine
                _tts_backend = "cosyvoice"
                _tts_error = None
                return _tts_engine
            except Exception as exc:  # pragma: no cover
                _tts_error = f"cosyvoice {type(exc).__name__}: {exc}"

        # 2) sherpa-onnx VITS：轻量、cp312 轮子、无需 torch
        engine = _load_sherpa_tts()
        if engine is not None:
            _tts_engine = engine
            _tts_backend = "sherpa"
            _tts_error = None
            return _tts_engine

        if _tts_error is None:
            _tts_error = (
                f"TTS model missing: cosyvoice={COSYVOICE_MODEL_DIR} "
                f"or sherpa={SHERPA_TTS_MODEL_DIR}"
            )
        return None


def _decode_pcm(audio_bytes: bytes) -> str:
    recognizer = _load_asr()
    if recognizer is None:
        raise HTTPException(status_code=503, detail=_asr_error or "ASR unavailable")
    samples = np.frombuffer(audio_bytes, dtype=np.int16).astype(np.float32) / 32768.0
    if samples.size == 0:
        return ""
    stream = recognizer.create_stream()
    stream.accept_waveform(TARGET_SAMPLE_RATE, samples)
    recognizer.decode_stream(stream)
    text = getattr(stream.result, "text", "") or ""
    return re.sub(r"<\|[^|]*\|>", "", text).strip()


def _resample_to_16k(samples: np.ndarray, sample_rate: int) -> np.ndarray:
    """降采样到 16kHz：先做简单低通抗混叠，再线性重采样。

    只用于 TTS 输出（44.1k/22.05k 等比 16k 高）。升采样场景直接线性插值。
    """
    if sample_rate == TARGET_SAMPLE_RATE or samples.size == 0:
        return samples
    src = np.asarray(samples, dtype=np.float32).reshape(-1)
    if sample_rate > TARGET_SAMPLE_RATE:
        # 63 抽头窗函数 sinc 低通，截止 0.45 * 目标采样率
        taps = 63
        cutoff = 0.45 * TARGET_SAMPLE_RATE / sample_rate
        n = np.arange(taps) - (taps - 1) / 2
        h = np.sinc(2 * cutoff * n) * np.hamming(taps)
        h /= max(h.sum(), 1e-9)
        src = np.convolve(src, h, mode="same").astype(np.float32)
    target_len = max(1, int(round(src.size * TARGET_SAMPLE_RATE / sample_rate)))
    src_x = np.linspace(0.0, 1.0, src.size, endpoint=False)
    dst_x = np.linspace(0.0, 1.0, target_len, endpoint=False)
    return np.interp(dst_x, src_x, src).astype(np.float32)


def _to_pcm16(samples: np.ndarray, sample_rate: int) -> bytes:
    samples = np.asarray(samples, dtype=np.float32).reshape(-1)
    samples = _resample_to_16k(samples, sample_rate)
    pcm = np.clip(samples, -1.0, 1.0)
    return (pcm * 32767.0).astype("<i2").tobytes()


def _synth_pcm(text: str, voice: str | None) -> bytes:
    model = _load_tts()
    if model is None:
        raise HTTPException(status_code=503, detail=_tts_error or "TTS unavailable")

    if _tts_backend == "sherpa":
        audio = model.generate(
            text,
            sid=SHERPA_TTS_SPEAKER_ID,
            speed=1.0,
        )
        return _to_pcm16(audio.samples, audio.sample_rate)

    chunks: list[bytes] = []
    selected = (voice or COSYVOICE_VOICE).strip() or COSYVOICE_VOICE

    # CosyVoice2/CosyVoice 的 inference_sft 返回 [{tts_speech: tensor}, ...]
    for item in model.inference_sft(text, selected, stream=False):
        speech = item.get("tts_speech") if isinstance(item, dict) else item
        if speech is None:
            continue
        arr = speech.detach().cpu().numpy() if hasattr(speech, "detach") else np.asarray(speech)
        chunks.append(_to_pcm16(arr, COSYVOICE_SAMPLE_RATE))
    return b"".join(chunks)


class TTSRequest(BaseModel):
    text: str
    voice: str | None = None


@app.get("/health")
def health():
    return {
        "ok": True,
        "asr": _asr_engine is not None or _load_asr() is not None,
        "tts": _tts_engine is not None or _load_tts() is not None,
        "asr_error": _asr_error,
        "tts_error": _tts_error,
        "tts_backend": _tts_backend,
        "sensevoice_dir": str(SENSEVOICE_MODEL_DIR),
        "cosyvoice_dir": str(COSYVOICE_MODEL_DIR),
        "sherpa_tts_dir": str(SHERPA_TTS_MODEL_DIR),
        "sample_rate": TARGET_SAMPLE_RATE,
    }


@app.post("/asr")
async def asr(request: Request, authorization: str | None = Header(default=None)):
    _check_token(authorization)
    audio = await request.body()
    if len(audio) < 8000:
        return {"text": ""}
    # CPU 推理放线程，避免阻塞事件循环
    import asyncio

    text = await asyncio.to_thread(_decode_pcm, audio)
    return {"text": text}


@app.post("/tts")
def tts(payload: TTSRequest, authorization: str | None = Header(default=None)):
    _check_token(authorization)
    text = (payload.text or "").strip()
    if not text:
        raise HTTPException(status_code=400, detail="text is empty")
    pcm = _synth_pcm(text, payload.voice)
    if not pcm:
        raise HTTPException(status_code=500, detail="TTS produced no audio")
    return Response(
        content=pcm,
        media_type="application/octet-stream",
        headers={"X-Sample-Rate": str(TARGET_SAMPLE_RATE), "X-Audio-Format": "pcm_s16le"},
    )


if __name__ == "__main__":  # pragma: no cover
    import uvicorn

    uvicorn.run(
        "voice_sidecar:app",
        host=os.getenv("VOICE_SIDECAR_HOST", "127.0.0.1"),
        port=int(os.getenv("VOICE_SIDECAR_PORT", "8100")),
    )