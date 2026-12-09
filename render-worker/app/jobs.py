"""Background jobs. With REDIS_URL set, jobs go to an RQ queue (run `rq worker reels`);
without it they run on a single in-process thread, which is fine for local dev.
Job state lives in DATA_DIR/jobs/<id>.json either way, so the API reads it the same way."""
from __future__ import annotations

import logging
import os
import time
import traceback
from concurrent.futures import ThreadPoolExecutor

from .storage import new_job, update_job

log = logging.getLogger("jobs")
QUEUE = "reels"
REDIS_URL = os.environ.get("REDIS_URL")
_local = ThreadPoolExecutor(max_workers=1, thread_name_prefix="job") if not REDIS_URL else None
_queue = None


def _get_queue():
    global _queue
    if _queue is None:
        from redis import Redis
        from rq import Queue
        _queue = Queue(QUEUE, connection=Redis.from_url(REDIS_URL), default_timeout=3600)
    return _queue


def run_job(job_id: str, kind: str, payload: dict) -> None:
    """Entry point for both the RQ worker and the local thread."""
    from .render import render_job
    from .voice import voice_job, voice_job_on_file
    handler = {"render": render_job, "voice": voice_job, "voice_on_file": voice_job_on_file}[kind]
    last = [0.0]

    def progress(p):
        now = time.time()
        if now - last[0] > 0.4 or p >= 100:
            last[0] = now
            update_job(job_id, progress=int(p))

    update_job(job_id, status="running", started_at=time.time())
    try:
        result, warnings = handler(payload, progress)
        update_job(job_id, status="done", progress=100, result=result, warnings=warnings, finished_at=time.time())
    except Exception as e:  # noqa: BLE001 - every failure must land in the job record
        log.error("job %s failed: %s", job_id, traceback.format_exc())
        update_job(job_id, status="failed", error=str(e) or e.__class__.__name__, finished_at=time.time())


def submit(kind: str, payload: dict) -> dict:
    job = new_job(kind)
    if REDIS_URL:
        _get_queue().enqueue(run_job, job["id"], kind, payload, job_id=job["id"])
    else:
        _local.submit(run_job, job["id"], kind, payload)
    return job
