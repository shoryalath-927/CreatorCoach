-- Baseline: schema that ddl-auto:update produced before Flyway was introduced.
-- This file runs only on a fresh production install.
-- Existing databases are baselined at V1 via spring.flyway.baseline-on-migrate=true.

CREATE TABLE ig_account (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    ig_user_id      VARCHAR(64)   NOT NULL UNIQUE,
    username        VARCHAR(100),
    account_type    VARCHAR(32),
    followers_count BIGINT,
    media_count     BIGINT,
    category        VARCHAR(64),
    access_token    VARCHAR(2048) NOT NULL,
    token_expires_at    TIMESTAMP(6),
    token_refreshed_at  TIMESTAMP(6),
    connected_at        TIMESTAMP(6) NOT NULL,
    last_synced_at      TIMESTAMP(6),
    last_sync_error VARCHAR(1000)
);

CREATE TABLE ig_reel (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id      BIGINT       NOT NULL,
    media_id        VARCHAR(64)  NOT NULL UNIQUE,
    caption         TEXT,
    posted_at       TIMESTAMP(6) NOT NULL,
    permalink       VARCHAR(500),
    thumbnail_url   VARCHAR(2000),
    duration_sec    INT,
    last_snapshot_at TIMESTAMP(6),
    INDEX idx_reel_account_posted (account_id, posted_at),
    CONSTRAINT fk_reel_account FOREIGN KEY (account_id) REFERENCES ig_account(id)
);

CREATE TABLE ig_reel_snapshot (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    reel_id         BIGINT       NOT NULL,
    taken_at        TIMESTAMP(6) NOT NULL,
    hours_since_post DOUBLE      NOT NULL,
    views           BIGINT,
    reach           BIGINT,
    likes           BIGINT,
    comments        BIGINT,
    shares          BIGINT,
    saved           BIGINT,
    reposts         BIGINT,
    avg_watch_time_ms BIGINT,
    skip_rate       DOUBLE,
    INDEX idx_snapshot_reel_taken (reel_id, taken_at),
    CONSTRAINT fk_snapshot_reel FOREIGN KEY (reel_id) REFERENCES ig_reel(id)
);

CREATE TABLE ig_follower_hour (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id   BIGINT    NOT NULL,
    day_date     DATE      NOT NULL,
    hour_of_day  INT       NOT NULL,
    online_count BIGINT    NOT NULL,
    CONSTRAINT uq_follower_hour UNIQUE (account_id, day_date, hour_of_day),
    CONSTRAINT fk_follower_account FOREIGN KEY (account_id) REFERENCES ig_account(id)
);

CREATE TABLE ai_report (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    reel_id        BIGINT       NOT NULL,
    overall_score  INT,
    summary        VARCHAR(2000),
    strong_points  TEXT,
    weak_points    TEXT,
    next_action    VARCHAR(2000),
    source         VARCHAR(16)  NOT NULL,
    model          VARCHAR(100),
    based_on_hours DOUBLE,
    created_at     TIMESTAMP(6) NOT NULL,
    INDEX idx_ai_report_reel (reel_id, created_at),
    CONSTRAINT fk_ai_report_reel FOREIGN KEY (reel_id) REFERENCES ig_reel(id)
);
