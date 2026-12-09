#!/usr/bin/env bash
# Local dev: starts the API on :8001. Jobs run in-process unless REDIS_URL is set,
# in which case also start a job runner:  ./run.sh worker
set -euo pipefail
cd "$(dirname "$0")"
if [ "$(uname)" = Darwin ]; then
  # Pillow finds Homebrew's fribidi here (needed to shape Devanagari captions)
  export DYLD_LIBRARY_PATH="/opt/homebrew/lib${DYLD_LIBRARY_PATH:+:$DYLD_LIBRARY_PATH}"
  export OBJC_DISABLE_INITIALIZE_FORK_SAFETY=YES
fi
[ -f .env ] && { set -a; source .env; set +a; }
if [ "${1:-}" = worker ]; then
  exec .venv/bin/rq worker reels --url "${REDIS_URL:?set REDIS_URL}"
fi
exec .venv/bin/uvicorn app.main:app --host "${HOST:-127.0.0.1}" --port "${PORT:-8001}"
