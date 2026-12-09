"""Files and job state on local disk (a shared volume when the worker runs separately)."""
from __future__ import annotations

import json
import os
import time
import uuid
from pathlib import Path

DATA_DIR = Path(os.environ.get("DATA_DIR", Path(__file__).resolve().parent.parent / "data"))
FILES = DATA_DIR / "files"
JOBS = DATA_DIR / "jobs"
WORK = DATA_DIR / "work"
SCENE_CACHE = DATA_DIR / "cache" / "scenes"
for d in (FILES, JOBS, WORK, SCENE_CACHE):
    d.mkdir(parents=True, exist_ok=True)

CONTENT_TYPES = {"mp4": "video/mp4", "wav": "audio/wav", "png": "image/png", "json": "application/json",
                 "mp3": "audio/mpeg", "m4a": "audio/mp4"}


def new_file(ext: str) -> tuple[str, Path]:
    fid = uuid.uuid4().hex
    return fid, FILES / f"{fid}.{ext}"


def file_path(fid: str) -> Path | None:
    if not fid.isalnum():
        return None
    for p in FILES.glob(f"{fid}.*"):
        if not p.name.endswith(".part"):
            return p
    return None


def write_json_atomic(path: Path, data) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False))
    os.replace(tmp, path)


def new_job(kind: str) -> dict:
    job = {"id": uuid.uuid4().hex, "type": kind, "status": "queued", "progress": 0, "result": None,
           "warnings": [], "error": None, "created_at": time.time(), "finished_at": None}
    write_json_atomic(JOBS / f"{job['id']}.json", job)
    return job


def read_job(jid: str) -> dict | None:
    if not jid.isalnum():
        return None
    p = JOBS / f"{jid}.json"
    return json.loads(p.read_text()) if p.exists() else None


def update_job(jid: str, **fields) -> dict:
    job = read_job(jid) or {"id": jid}
    job.update(fields)
    write_json_atomic(JOBS / f"{jid}.json", job)
    return job
