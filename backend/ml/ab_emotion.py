"""表情模型 A/B 评估：rafmix4（当前默认）vs HSEmotion EfficientNet-B0。

数据：backend/ml/data/fer2013/test_raf.pt（RAF-DB 真实场景测试集，3068 张，7 类）
用法：
    python backend/ml/ab_emotion.py            # 全量
    python backend/ml/ab_emotion.py --limit 300
    python backend/ml/ab_emotion.py --no-tta

输出：每个模型的准确率、各类召回率、混淆最多的类别对；结果写入
backend/ml/runs/emotion_ab_<timestamp>.json。
"""
from __future__ import annotations

import argparse
import json
import pickle
import time
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path

import cv2
import numpy as np

REPO_DIR = Path(__file__).resolve().parents[2]
FRONTEND_MODELS = REPO_DIR / "frontend" / "public" / "models"
BACKEND_MODELS = REPO_DIR / "backend" / "models"
_TEST_SET = Path(__file__).resolve().parent / "data" / "fer2013" / "test_raf.pt"

# rafmix4 训练/导出类序（frontend/src/composables/useEmotionDetection.ts）
RAF_CLASSES = ["angry", "disgusted", "fearful", "happy", "neutral", "sad", "surprised"]
# HSEmotion 官方类序（hsemotion_onnx/facial_emotions.py）
HSE_CLASSES = ["angry", "contempt", "disgusted", "fearful", "happy", "neutral", "sad", "surprised"]
EVAL_CLASSES = ["angry", "disgusted", "fearful", "happy", "neutral", "sad", "surprised"]
# 测试集标签 -> 统一标签
LABEL_MAP = {
    "angry": "angry",
    "anger": "angry",
    "disgust": "disgusted",
    "disgusted": "disgusted",
    "fear": "fearful",
    "fearful": "fearful",
    "happy": "happy",
    "happiness": "happy",
    "neutral": "neutral",
    "sad": "sad",
    "sadness": "sad",
    "surprise": "surprised",
    "surprised": "surprised",
}


def _softmax(x: np.ndarray) -> np.ndarray:
    x = x.astype(np.float32)
    x = x - x.max()
    e = np.exp(x)
    return e / max(e.sum(), 1e-9)


def _prep_raf(bgr: np.ndarray) -> np.ndarray:
    gray = cv2.cvtColor(bgr, cv2.COLOR_BGR2GRAY)
    gray = cv2.resize(gray, (80, 80), interpolation=cv2.INTER_AREA).astype(np.float32) / 255.0
    x = (gray - 0.5) / 0.5
    return np.repeat(x[None, ...], 3, axis=0)


def _prep_hse(bgr: np.ndarray, rgb: bool = True) -> np.ndarray:
    img = cv2.resize(bgr, (224, 224), interpolation=cv2.INTER_AREA)
    if rgb:
        img = cv2.cvtColor(img, cv2.COLOR_BGR2RGB)
    x = img.astype(np.float32) / 255.0
    mean = np.array([0.485, 0.456, 0.406], dtype=np.float32)
    std = np.array([0.229, 0.224, 0.225], dtype=np.float32)
    x = (x - mean) / std
    return np.transpose(x, (2, 0, 1))


class OnnxModel:
    def __init__(self, path: Path, output_name: str | None = None):
        self.net = cv2.dnn.readNetFromONNX(str(path))
        self.net.setPreferableBackend(cv2.dnn.DNN_BACKEND_OPENCV)
        self.net.setPreferableTarget(cv2.dnn.DNN_TARGET_CPU)
        names = self.net.getUnconnectedOutLayersNames()
        self.output_name = output_name or (names[0] if names else "")

    def logits(self, batch: np.ndarray) -> np.ndarray:
        self.net.setInput(batch)
        out = self.net.forward([self.output_name])[0]
        return np.asarray(out).reshape(out.shape[0], -1)


def _accuracy_and_recall(y_true: list[str], y_pred: list[str]) -> dict:
    n = len(y_true)
    correct = sum(1 for t, p in zip(y_true, y_pred) if t == p)
    per_class = {}
    for label in EVAL_CLASSES:
        idx = [i for i, t in enumerate(y_true) if t == label]
        if not idx:
            continue
        hit = sum(1 for i in idx if y_pred[i] == label)
        per_class[label] = {"total": len(idx), "recall": hit / len(idx)}
    confusions = Counter(
        (t, p) for t, p in zip(y_true, y_pred) if t != p
    ).most_common(5)
    return {
        "total": n,
        "accuracy": correct / max(n, 1),
        "per_class": per_class,
        "top_confusions": [{"true": t, "pred": p, "count": c} for (t, p), c in confusions],
    }


def evaluate(model: OnnxModel, samples: list[dict], preprocess, class_names: list[str],
             drop_index: int | None, tta: bool, batch_size: int) -> dict:
    y_true: list[str] = []
    y_pred: list[str] = []
    t0 = time.perf_counter()
    for start in range(0, len(samples), batch_size):
        chunk = samples[start:start + batch_size]
        batch = []
        for s in chunk:
            bgr = cv2.imdecode(np.frombuffer(s["img_bytes"], np.uint8), cv2.IMREAD_COLOR)
            if bgr is None:
                batch.append(None)
                continue
            batch.append(preprocess(bgr))
        valid = [x for x in batch if x is not None]
        if not valid:
            continue
        logits = model.logits(np.stack(valid, axis=0))
        if tta:
            flip = model.logits(np.stack([x[:, :, ::-1].copy() for x in valid], axis=0))
            logits = 0.5 * (logits + flip)
        vi = 0
        for s, x in zip(chunk, batch):
            if x is None:
                continue
            row = logits[vi]
            vi += 1
            if drop_index is not None:
                row = np.delete(row, drop_index)
            pred = class_names[int(np.argmax(_softmax(row)))]
            true = LABEL_MAP.get(str(s["labels"]).lower(), str(s["labels"]).lower())
            if pred not in EVAL_CLASSES or true not in EVAL_CLASSES:
                # contempt / 未知标签：不计入准确率
                continue
            y_true.append(true)
            y_pred.append(pred)
    report = _accuracy_and_recall(y_true, y_pred)
    report["seconds"] = round(time.perf_counter() - t0, 2)
    return report


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=0)
    parser.add_argument("--batch-size", type=int, default=8)
    parser.add_argument("--no-tta", action="store_true")
    args = parser.parse_args()

    samples = pickle.loads(_TEST_SET.read_bytes())
    if args.limit:
        samples = samples[: args.limit]
    tta = not args.no_tta
    print(f"test samples: {len(samples)}  tta={tta}  batch={args.batch_size}")

    raf = OnnxModel(FRONTEND_MODELS / "emotion_se80_rafmix4.onnx", "logits")
    hse_path = FRONTEND_MODELS / "emotion_enet_b0_8_best_afew.onnx"
    if not hse_path.is_file():
        hse_path = BACKEND_MODELS / "emotion_enet_b0_8_best_afew.onnx"
    hse = OnnxModel(hse_path, "output")

    results = {}
    results["rafmix4"] = evaluate(
        raf, samples, _prep_raf, RAF_CLASSES, None, tta, args.batch_size
    )
    print("rafmix4:", json.dumps(results["rafmix4"], ensure_ascii=False, indent=2))

    # HSEmotion 输出 8 类；去掉 contempt 后类序与 RAF_CLASSES 完全一致
    results["hsemotion_rgb"] = evaluate(
        hse, samples, lambda b: _prep_hse(b, rgb=True), RAF_CLASSES, 1, tta, args.batch_size
    )
    print("hsemotion_rgb:", json.dumps(results["hsemotion_rgb"], ensure_ascii=False, indent=2))

    results["hsemotion_bgr"] = evaluate(
        hse, samples, lambda b: _prep_hse(b, rgb=False), RAF_CLASSES, 1, tta, args.batch_size
    )
    print("hsemotion_bgr:", json.dumps(results["hsemotion_bgr"], ensure_ascii=False, indent=2))

    best = max(
        [("rafmix4", results["rafmix4"]), ("hsemotion_rgb", results["hsemotion_rgb"]),
         ("hsemotion_bgr", results["hsemotion_bgr"])],
        key=lambda kv: kv[1]["accuracy"],
    )
    summary = {
        "created_at": datetime.now().isoformat(timespec="seconds"),
        "samples": len(samples),
        "tta": tta,
        "best": best[0],
        "best_accuracy": best[1]["accuracy"],
        "results": results,
    }
    out_dir = Path(__file__).resolve().parent / "runs"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_file = out_dir / f"emotion_ab_{datetime.now().strftime('%Y%m%d_%H%M%S')}.json"
    out_file.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\nbest={best[0]} accuracy={best[1]['accuracy']:.4f}")
    print(f"report -> {out_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())