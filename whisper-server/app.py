import os
import tempfile
from threading import Lock
from typing import Any, Optional

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from faster_whisper import WhisperModel

app = FastAPI(title="SubStudio Whisper Server", version="1.0.0")

DEFAULT_MODEL = os.getenv("WHISPER_MODEL", "small")
AUTH_TOKEN = os.getenv("WHISPER_AUTH_TOKEN", "").strip()

_model_cache: dict[str, WhisperModel] = {}
_model_lock = Lock()


def _detect_device() -> tuple[str, str]:
    try:
        import ctranslate2  # type: ignore

        if ctranslate2.get_cuda_device_count() > 0:
            return "cuda", "float16"
    except Exception:
        pass
    return "cpu", "int8"


DEVICE, COMPUTE_TYPE = _detect_device()


def get_whisper_model(model_name: str) -> WhisperModel:
    chosen = (model_name or DEFAULT_MODEL).strip()
    with _model_lock:
        if chosen not in _model_cache:
            _model_cache[chosen] = WhisperModel(
                chosen,
                device=DEVICE,
                compute_type=COMPUTE_TYPE,
                cpu_threads=int(os.getenv("WHISPER_CPU_THREADS", "4")),
            )
        return _model_cache[chosen]


def verify_auth(authorization: Optional[str] = Header(default=None)) -> None:
    if not AUTH_TOKEN:
        return
    expected = f"Bearer {AUTH_TOKEN}"
    if authorization != expected:
        raise HTTPException(status_code=401, detail="Invalid or missing Bearer token")


def _split_segment_by_words(seg: Any) -> list[dict[str, Any]]:
    """
    Produces cinema-grade 1-2 line subtitle cues from word timestamps
    so long sentences split cleanly at punctuation or natural pauses.
    """
    words = getattr(seg, "words", None) or []
    text = (getattr(seg, "text", "") or "").strip()
    if not text:
        return []

    if len(text) <= 84 or not words:
        return [{
            "start": round(float(seg.start), 3),
            "end": round(max(float(seg.end), float(seg.start) + 0.4), 3),
            "text": text,
        }]

    cues: list[dict[str, Any]] = []
    buf_words: list[str] = []
    buf_start: Optional[float] = None
    buf_end: float = float(seg.start)

    for w in words:
        w_text = (getattr(w, "word", "") or "").strip()
        if not w_text:
            continue
        w_start = float(getattr(w, "start", buf_end))
        w_end = float(getattr(w, "end", w_start + 0.2))

        if buf_start is None:
            buf_start = w_start

        candidate = " ".join(buf_words + [w_text]).strip()
        duration = w_end - buf_start
        ends_sentence = w_text.endswith((".", "?", "!", "…"))
        ends_clause = w_text.endswith((",", ";", ":"))

        if buf_words and (len(candidate) > 78 or duration > 5.2):
            cues.append({
                "start": round(buf_start, 3),
                "end": round(max(buf_end, buf_start + 0.4), 3),
                "text": " ".join(buf_words).strip(),
            })
            buf_words = [w_text]
            buf_start = w_start
            buf_end = w_end
        else:
            buf_words.append(w_text)
            buf_end = w_end
            if (ends_sentence and len(candidate) >= 24) or (ends_clause and len(candidate) >= 48):
                cues.append({
                    "start": round(buf_start, 3),
                    "end": round(max(buf_end, buf_start + 0.4), 3),
                    "text": " ".join(buf_words).strip(),
                })
                buf_words = []
                buf_start = None

    if buf_words and buf_start is not None:
        cues.append({
            "start": round(buf_start, 3),
            "end": round(max(buf_end, buf_start + 0.4), 3),
            "text": " ".join(buf_words).strip(),
        })

    return cues


@app.get("/health")
def health(_: None = Depends(verify_auth)) -> dict[str, Any]:
    return {
        "status": "ok",
        "model": DEFAULT_MODEL,
        "device": f"{DEVICE}/{COMPUTE_TYPE}",
        "vadEnabled": True,
    }


@app.post("/transcribe")
@app.post("/v1/audio/transcriptions")
async def transcribe(
    file: UploadFile = File(...),
    model: str = Form(default=DEFAULT_MODEL),
    language: Optional[str] = Form(default=None),
    task: str = Form(default="transcribe"),
    word_timestamps: bool = Form(default=True),
    _: None = Depends(verify_auth),
) -> dict[str, Any]:
    suffix = os.path.splitext(file.filename or "audio.m4a")[1] or ".m4a"
    lang_arg = None if not language or language.lower() == "auto" else language.strip()
    task_arg = "translate" if task == "translate" else "transcribe"

    with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
        tmp.write(await file.read())
        tmp_path = tmp.name

    try:
        whisper = get_whisper_model(model)
        segments_iter, info = whisper.transcribe(
            tmp_path,
            language=lang_arg,
            task=task_arg,
            beam_size=5,
            best_of=5,
            temperature=[0.0, 0.2, 0.4, 0.6],
            condition_on_previous_text=False,
            vad_filter=True,
            vad_parameters={
                "min_silence_duration_ms": 500,
                "speech_pad_ms": 250,
            },
            word_timestamps=word_timestamps,
        )

        out_segments: list[dict[str, Any]] = []
        full_text_parts: list[str] = []
        for seg in segments_iter:
            txt = (seg.text or "").strip()
            if txt:
                full_text_parts.append(txt)
            out_segments.extend(_split_segment_by_words(seg))

        return {
            "text": " ".join(full_text_parts).strip(),
            "language": getattr(info, "language", lang_arg or "auto"),
            "segments": out_segments,
        }
    finally:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)
