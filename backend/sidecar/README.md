# 本地语音 sidecar（SenseVoice ASR + CosyVoice / Sherpa-ONNX TTS）

主后端保持 Python 3.13；本目录独立运行在 **Python 3.12**，避免 torch / CosyVoice / sherpa-onnx
与主服务的依赖互相覆盖。主服务未配置 sidecar 时继续走现有链路，不会受影响。

> 为什么不是 3.10：当前机器没有 3.10；sherpa-onnx 官方提供 cp312 轮子，
> SenseVoice ONNX 与 VITS TTS 都能在 3.12 跑通。CosyVoice 仍建议 3.10，属于可选增强。

## 目录约定

```text
backend/sidecar/
  voice_sidecar.py
  requirements.txt
  models/
    sense-voice/            # 可复用 backend/models/sense-voice
      model.int8.onnx
      tokens.txt
    vits-melo-tts-zh_en/    # 轻量中文 TTS（sherpa-onnx VITS，约 183MB）
      model.onnx
      tokens.txt
      lexicon.txt
      dict/
      *.fst
    cosyvoice/              # 可选；CosyVoice 官方模型目录（需要 torch，通常 3.10）
```

也可以通过环境变量指向已有目录：

- `SENSEVOICE_MODEL_DIR`
- `SHERPA_TTS_MODEL_DIR`
- `COSYVOICE_MODEL_DIR`

## 安装与启动

```bash
cd backend/sidecar
py -3.12 -m venv .venv
.venv/Scripts/python -m pip install -r requirements.txt   # Windows
# source .venv/bin/activate && pip install -r requirements.txt  # Linux/macOS

.venv/Scripts/python -m uvicorn voice_sidecar:app --host 127.0.0.1 --port 8100
```

如果要用 CosyVoice：按官方仓库安装 torch / cosyvoice，并把 `COSYVOICE_MODEL_DIR`
指到模型目录；sidecar 会优先使用 CosyVoice，失败再回退 sherpa VITS。

轻量中文 TTS 模型下载（sherpa-onnx 官方 release）：

```bash
curl -L -o models/vits-melo-tts-zh_en.tar.bz2 \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-melo-tts-zh_en.tar.bz2
tar -xjf models/vits-melo-tts-zh_en.tar.bz2 -C models
```

健康检查：

```bash
curl http://127.0.0.1:8100/health
```

返回中的 `tts_backend` 为 `cosyvoice` 或 `sherpa`；`sample_rate` 固定 16000。

## 主服务配置

在 `backend/.env` 中增加：

```dotenv
VOICE_SIDECAR_URL=http://127.0.0.1:8100
VOICE_SIDECAR_TOKEN=change-me
VOICE_SIDECAR_TIMEOUT=120
```

主服务的调用顺序变为：

1. `VOICE_SIDECAR_URL` 已配置 → `/asr` 或 `/tts`
2. sidecar 不可用 / 返回空 → 本地 SenseVoice（ASR）
3. 再失败 → 云端 qwen-audio-asr（ASR）
4. TTS sidecar 失败 → Edge TTS → Token Plan（TTS）

## 实测记录（2026-12-09）

- `/health`：`asr=true, tts=true, tts_backend=sherpa, sample_rate=16000`
- TTS：中文 18 字 → 4.47s / 143002 bytes（16kHz/16bit/单声道）
- ASR 回灌同一段 PCM：`你好，欢迎使用免小程智慧校园系统，今天也要好好学习。`
  （“绵小城”被识别成“免小程”，属轻量模型近音误差；主链路仍优先云端 ASR）
- 降采样：44.1kHz → 16kHz，先 63 抽头低通再线性重采样，避免混叠与变调。