# Creator Coach: Instagram Reels analytics + AI coach (phase 1)

## What it does

1. The creator clicks **Connect Instagram** once.
2. Every 30 minutes the backend checks his reels. Each reel gets a metrics **snapshot** at 1h, 3h, 6h, 24h, 48h, 72h and 7 days after posting, which shows how it grew.
3. Once a day it saves **when his followers are online**, because Instagram only keeps 30 days of this.
4. On any reel he can press **Generate report**. The tool compares the reel with his own last 20 reels *at the same age* and explains what worked, what to fix, and one thing to try next.
5. The account page shows the **best time to post**: 70% weight on when followers are online, 30% on which posting hours worked for his past reels.

```mermaid
flowchart LR
  A[Connect Instagram] --> B[Sync reels every 30 min]
  B --> C[Snapshots 1h / 24h / 48h / 7d]
  C --> D[Benchmark vs own last 20 reels]
  D --> E[AI report: strong / weak / next]
  F[Daily: followers online by hour] --> G[Best time to post]
  C --> G
```

## Project layout

| Folder | What's inside |
|---|---|
| `backend/` | Spring Boot 3.5, Java 21, JPA (MySQL, or H2 for dev), Spring AI (OpenAI-compatible) |
| `frontend/` | Angular 20 dashboard: accounts, reels list, best time, reel detail with growth chart and report, Reel Studio |
| `render-worker/` | Reel Studio: Python + FastAPI service that renders storyboards (pycairo + ffmpeg), music/SFX, Sarvam voice and captions |
| `docker-compose.yml` | Local MySQL 8.4, plus Redis and the render worker for Reel Studio |

| Backend package | Responsibility |
|---|---|
| `instagram/InstagramClient` | OAuth, `/me`, `/me/media`, reel insights (falls back per metric), `online_followers` |
| `service/AuthService` | Login flow, CSRF state, long-lived token, daily token refresh |
| `service/SyncService` | Reel upsert, snapshot schedule, follower-hours storage |
| `service/ScheduledJobs` | Cron jobs: sync (every 30 min), follower hours (03:30 IST) |
| `service/BenchmarkService` | Same-age comparison with own median, plus strong/weak signals |
| `service/ReportService` | LLM report from those signals; rules-only fallback if AI is off |
| `service/BestTimeService` | Best posting windows in IST |
| `config/TokenCipher` | AES-256-GCM encryption of access tokens at rest |

## Reel Studio

Build an explainer reel inside the app: pick a template or write a storyboard → preview frames → render →
add AI voice (or upload your own per line) → download the MP4 → after posting, link it to the synced
Instagram reel so the coach analyses it. Linking also fills in the reel's length, which unlocks watch-completion %.

```mermaid
flowchart LR
  A[Storyboard JSON] --> B[Preview frame]
  A --> C[Render: 1 mp4 per scene, cached] --> D[Concat + music/SFX bed]
  D --> E[Voice: Sarvam TTS or uploads, fit to slots]
  E --> F[Duck music, loudnorm, captions] --> G[Download MP4]
  G --> H[Post on Instagram] --> I[Link to synced reel]
```

**Run the worker** (needs ffmpeg and cairo: `brew install ffmpeg cairo pkgconf fribidi`):

```bash
cd render-worker
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
cp .env.example .env          # SARVAM_API_KEY for AI voice; without it only uploaded clips work
./run.sh                      # http://localhost:8001, jobs run in-process
# with Redis instead: set REDIS_URL in .env, then also run ./run.sh worker
```

Or with Docker: `docker compose up -d redis render-worker render-jobs`. The backend finds the worker
through `RENDER_WORKER_URL` (default `http://localhost:8001`).

**Storyboards are data.** Each scene has a `type`, a `duration` and typed `params`. Times inside a scene are
seconds from the scene's start. The three templates in `render-worker/app/templates.py` show every scene type:

| Scene type | What it shows | Timeline params |
|---|---|---|
| `interview_hook` | Chat card, question typed out, answer bubble | `typing_cps`, `answer_delay` |
| `concept_title` | Big title + optional `split_bar` / `toll_booth` / `belt` illustration | none |
| `pipeline_steps` | Stations on a belt, moving artifact, servers going LIVE | `steps[{t, station, status}]`, `deploy_at` |
| `canary_split` | Load balancer, v1/v2 rows, traffic share bar | `timeline[{t, share, state}]` (`ok`/`error`/`rollback`) |
| `autoscaling` | Load balancer, server slots, CPU meter | `timeline[{t, cpu, servers}]`, `threshold` |
| `info_steps` | Step cards that tick off | `steps[{text, at}]` |
| `save_cta` | Bookmark tap + headline | `tap_at` |
| `outro` | Recap with checks + next-part teaser | none |

Full schema: `GET http://localhost:8001/schema`.

**Output rules.** 1080×1920, 30 fps, libx264 `veryfast` CRF 20. One mp4 per scene, written as `*.part.mp4` and
then renamed, at most 2 scenes in parallel, joined with `-c copy`. Unchanged scenes are reused from the cache.
Content stays above the bottom 400 px (Instagram UI). Captions sit in the band just above that.
Sound effects come from the storyboard, nothing is placed by hand: typing clicks, whoosh on scene/step
changes, pop on spawns, tick on checks, chime on LIVE/100%, riser + alarm when CPU crosses the threshold,
fail tone on rollback.

**Voice.** Sarvam `bulbul:v3` (`hi-IN`, default speaker `shubh`). Write Hindi in Devanagari and tech words in
English. Each line runs from its scene start + offset until the next line or the end of its scene.
It is sped up to 1.3× at most, and anything that still doesn't fit comes back as a warning on that line.
Music ducks under the voice (sidechaincompress threshold 0.02, ratio 10, attack 15, release 350;
voice weight 1.6), then loudnorm I=-14, TP=-1.5. Captions time each word by its length, refined
with silencedetect, and highlight the current word in saffron. Turn them off per reel.

| Method | Path (backend) | Purpose |
|---|---|---|
| GET | `/api/studio/templates` | Starter storyboards |
| GET/POST | `/api/studio/projects` | List (`?accountId=`, `?reelId=`) / create (`templateId` optional) |
| GET/PATCH/DELETE | `/api/studio/projects/{id}` | Project with storyboard, lines, latest jobs |
| POST | `/api/studio/projects/{id}/preview` | `{scene, t, storyboard?}` → PNG (works on unsaved edits) |
| POST | `/api/studio/projects/{id}/render` | Start a render job |
| PUT | `/api/studio/projects/{id}/voice-lines` | Replace voice lines |
| POST | `/api/studio/projects/{id}/voice-lines/{lineId}/upload` | Own-voice clip for one line |
| POST | `/api/studio/projects/{id}/voice` | `{captions, speaker, pace}` → voice job (needs an up-to-date render) |
| GET | `/api/studio/jobs/{id}` and `/jobs/{id}/file?kind=&download=` | Job status, stream/download output (Range supported) |
| POST/DELETE | `/api/studio/projects/{id}/link` | Link/unlink the posted reel |

## 1. Meta app setup (one-time)

1. Go to developers.facebook.com, **Create app**, and pick the Instagram use case ("API setup with Instagram login").
2. Copy the **Instagram app ID** and **Instagram app secret** into `IG_CLIENT_ID` and `IG_CLIENT_SECRET`.
3. Under **Business login settings**, add the OAuth redirect URI: `http://localhost:8080/api/auth/instagram/callback`. For production, use your HTTPS domain; it must match `IG_REDIRECT_URI` exactly.
4. Permissions used: `instagram_business_basic` and `instagram_business_manage_insights`.
5. While the app is in **development mode**, add your friend's Instagram account as a tester under App roles, and have him accept the invite. Meta **App Review** is needed only before other creators can connect.
6. His account must be a **Creator or Business** account. The app rejects personal accounts with a clear message.

## 2. Run locally

```bash
# database
docker compose up -d mysql

# backend
cd backend
cp .env.example .env              # fill in IG_*, TOKEN_ENCRYPTION_KEY, OPENAI_API_KEY
set -a; source .env; set +a
mvn spring-boot:run               # http://localhost:8080

# or, without MySQL:
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# frontend
cd ../frontend
npm install
npm start                         # http://localhost:4200 (proxies /api to :8080)
```

To run with no AI key, set `AI_CHAT_PROVIDER=none`. Reports then come from the rules engine, using the same numbers.

To get reports in Hinglish, set `REPORT_LANGUAGE="simple Hinglish (Hindi in Roman script)"`.

## 3. API

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/auth/instagram/login` | Redirects to Instagram consent |
| GET | `/api/auth/instagram/callback` | Instagram returns here, then redirects to the dashboard |
| GET | `/api/accounts` | Connected accounts |
| PATCH | `/api/accounts/{id}` | `{ "category": "comedy" }` |
| POST | `/api/accounts/{id}/sync` | Sync now (reels, due snapshots, follower hours) |
| GET | `/api/accounts/{id}/reels` | Reels with latest snapshot and report score |
| GET | `/api/accounts/{id}/best-time` | 24-hour scores and top 3 windows (IST) |
| GET | `/api/reels/{id}` | Snapshots, benchmark, latest report |
| PATCH | `/api/reels/{id}` | `{ "durationSec": 28 }`, which unlocks watch-completion % |
| POST | `/api/reels/{id}/snapshot` | Take a snapshot now |
| POST | `/api/reels/{id}/report` | Generate the AI or rules report |

## 4. Data model

| Table | Holds |
|---|---|
| `ig_account` | Profile, category, encrypted long-lived token, sync status |
| `ig_reel` | Media id, caption, posted time, permalink, optional duration |
| `ig_reel_snapshot` | Views, reach, likes, comments, shares, saved, reposts, avg watch time, 3-sec skip rate, hours since post |
| `ig_follower_hour` | Followers online per day and hour (kept beyond Instagram's 30 days) |
| `ai_report` | Score, summary, strong and weak points (JSON), next action, source (ai or rules) |

## 5. Things to verify on first run

| Item | Why |
|---|---|
| `mvn package` compiles | The backend was written without access to Maven Central, so it hasn't been compiled yet. Fix any small issues on first build. |
| Spring AI version (`1.1.0` in pom) | If Maven can't resolve it, use the latest 1.x from Maven Central. |
| `IG_ONLINE_FOLLOWERS_ZONE` | Instagram's hour buckets may not be in IST. Compare with "Most active times" in the Instagram app and adjust. |
| `reels_skip_rate` scale | Stored as 0–100. The code rescales a 0–1 value automatically; check that the numbers look sane. |
| `views`, `reels_skip_rate`, `total_interactions` | Meta marks these "in development", so they may be missing for some reels. The client then fetches each metric separately and stores missing values as null, never 0. |
| Insights delay | Meta says insights can lag up to 48 hours, so early snapshots may undercount. |

## 6. Before going public

- Add login for the dashboard. Phase 1 has **no user auth**, so don't expose it to the internet as-is.
- Move OAuth `state` from memory to Redis if you run more than one instance.
- Replace `ddl-auto: update` with Flyway migrations.
- Submit for Meta App Review.

## Next phases

| Phase | Feature |
|---|---|
| 2 | Pre-upload coach: upload a draft, FFmpeg keyframes and transcript (Sarvam/Whisper), LLM vision review of hook, pacing and clarity, then captions and hashtags |
| 3 | Day-of-week best time, plus a "post now / wait" nudge |
| 4 | Category benchmarks across creators, trend ideas, media kit for brand deals |
