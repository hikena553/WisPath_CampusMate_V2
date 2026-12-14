"""情绪落库去重：同一表情连续帧只记一次，情绪变化必须保留。"""
from app.services.voice_service import collapse_emotion_transitions


def test_collapse_keeps_only_transition_points():
    timeline = [
        {"emotion": "neutral", "confidence": 0.8},
        {"emotion": "neutral", "confidence": 0.7},
        {"emotion": "happy", "confidence": 0.9},
        {"emotion": "happy", "confidence": 0.85},
        {"emotion": "neutral", "confidence": 0.6},
    ]

    out = collapse_emotion_transitions(timeline)

    assert [item["emotion"] for item in out] == ["neutral", "happy", "neutral"]
    assert out[0]["confidence"] == 0.8
    assert out[1]["confidence"] == 0.9


def test_collapse_ignores_empty_labels():
    timeline = [
        {"emotion": "", "confidence": 0.2},
        {"emotion": "sad", "confidence": 0.7},
        {"emotion": "sad", "confidence": 0.6},
    ]

    out = collapse_emotion_transitions(timeline)

    assert [item["emotion"] for item in out] == ["sad"]


def test_collapse_empty_timeline():
    assert collapse_emotion_transitions([]) == []