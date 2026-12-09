FROM python:3.11-slim
RUN apt-get update && apt-get install -y --no-install-recommends \
      ffmpeg libcairo2-dev pkg-config gcc libfribidi0 libraqm0 fonts-noto-core \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app
ENV DATA_DIR=/data REEL_FONT="Noto Sans" PYTHONUNBUFFERED=1
EXPOSE 8001
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8001"]
