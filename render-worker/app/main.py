"""Render worker HTTP API. Called by the Spring Boot backend only (no auth: keep it off the internet)."""
from __future__ import annotations

from typing import Any, Optional

from fastapi import FastAPI, File, HTTPException, UploadFile
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel, Field, ValidationError

from . import jobs
from .render import preview_png
from .schema import Storyboard, format_errors
from .storage import CONTENT_TYPES, file_path, read_job
from .templates import TEMPLATES
from .voice import store_upload

app = FastAPI(title="Creator Coach render worker", version="1")


def _storyboard(data: Any) -> Storyboard:
    try:
        return Storyboard.model_validate(data)
    except ValidationError as e:
        raise HTTPException(422, f"Storyboard problem: {format_errors(e)}")


class PreviewRequest(BaseModel):
    storyboard: dict
    scene: int = 0
    t: float = 0.0


class RenderRequest(BaseModel):
    storyboard: dict


class VoiceLine(BaseModel):
    id: Optional[int] = Field(None, description="Caller's line id, echoed back in results and warnings")
    text: Optional[str] = None
    caption: Optional[str] = None
    scene: Optional[int] = None
    offset: Optional[float] = None
    start: Optional[float] = None
    end: Optional[float] = None
    audio_file: Optional[str] = Field(None, description="Uploaded own-voice clip (from POST /uploads)")


class VoiceOptions(BaseModel):
    speaker: str = "shubh"
    pace: Optional[float] = Field(None, ge=0.5, le=2.0)
    language: str = "hi-IN"
    model: str = "bulbul:v3"


class VoiceRequest(BaseModel):
    render_job_id: Optional[str] = None      # voice over a rendered storyboard
    source_file_id: Optional[str] = None     # voice over an uploaded video
    source_duration: Optional[float] = None  # required when source_file_id is set
    lines: list[VoiceLine]
    voice: VoiceOptions = VoiceOptions()
    captions: bool = True


@app.get("/health")
def health():
    return {"status": "ok", "queue": "redis" if jobs.REDIS_URL else "local"}


@app.get("/templates")
def templates():
    return list(TEMPLATES.values())


@app.get("/schema")
def schema():
    return Storyboard.model_json_schema()


@app.post("/validate")
def validate(req: RenderRequest):
    sb = _storyboard(req.storyboard)
    return {"ok": True, "duration": sb.total,
            "scenes": [{"start": s, "duration": d, "type": sc.type} for (s, d), sc in zip(sb.timeline(), sb.scenes)]}


@app.post("/preview")
def preview(req: PreviewRequest):
    sb = _storyboard(req.storyboard)
    try:
        png = preview_png(sb, req.scene, req.t)
    except ValueError as e:
        raise HTTPException(422, str(e))
    return Response(png, media_type="image/png", headers={"Cache-Control": "no-store"})


@app.post("/render")
def render(req: RenderRequest):
    sb = _storyboard(req.storyboard)
    job = jobs.submit("render", {"storyboard": sb.model_dump(mode="json")})
    return job


@app.get("/jobs/{job_id}")
def job(job_id: str):
    j = read_job(job_id)
    if not j:
        raise HTTPException(404, "Job not found")
    return j


@app.post("/voice")
def voice(req: VoiceRequest):
    if not req.lines:
        raise HTTPException(422, "Add at least one voice line")
    if req.source_file_id:
        if not req.source_duration or req.source_duration <= 0:
            raise HTTPException(422, "source_duration is required when using source_file_id")
        from .storage import file_path as fp
        if not fp(req.source_file_id):
            raise HTTPException(404, "Source video not found; upload it again")
        payload = {
            "source_file": req.source_file_id,
            "duration": req.source_duration,
            "lines": [ln.model_dump() for ln in req.lines],
            "voice": req.voice.model_dump(),
            "captions": req.captions,
        }
        return jobs.submit("voice_on_file", payload)
    if not req.render_job_id:
        raise HTTPException(422, "Provide render_job_id or source_file_id")
    rj = read_job(req.render_job_id)
    if not rj or rj.get("type") != "render":
        raise HTTPException(404, "Render job not found")
    if rj["status"] != "done":
        raise HTTPException(409, "The video render has not finished yet")
    payload = {"render": rj["result"], "lines": [ln.model_dump() for ln in req.lines],
               "voice": req.voice.model_dump(), "captions": req.captions}
    return jobs.submit("voice", payload)


@app.post("/uploads")
async def upload(file: UploadFile = File(...)):
    data = await file.read()
    if len(data) > 25 * 1024 * 1024:
        raise HTTPException(413, "Clip is larger than 25 MB")
    try:
        return store_upload(data, file.filename or "clip.wav")
    except ValueError as e:
        raise HTTPException(422, str(e))


@app.post("/video-uploads")
async def video_upload(file: UploadFile = File(...)):
    """Upload an existing reel/video for scripting and auto-sync voiceover."""
    data = await file.read()
    if len(data) > 500 * 1024 * 1024:
        raise HTTPException(413, "Video is larger than 500 MB")
    try:
        from .voice import store_video_upload
        return store_video_upload(data, file.filename or "video.mp4")
    except ValueError as e:
        raise HTTPException(422, str(e))


@app.get("/files/{file_id}")
def files(file_id: str):
    p = file_path(file_id)
    if not p:
        raise HTTPException(404, "File not found")
    return FileResponse(p, media_type=CONTENT_TYPES.get(p.suffix.lstrip("."), "application/octet-stream"))
