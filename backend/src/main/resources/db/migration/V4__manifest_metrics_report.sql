-- Section 1: reel_manifest table
CREATE TABLE IF NOT EXISTS reel_manifest (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id              BIGINT       NOT NULL,
    reel_id                 BIGINT,
    manifest_version        INT          NOT NULL DEFAULT 1,
    account_handle          VARCHAR(100),
    title                   VARCHAR(500),
    topic                   VARCHAR(200),
    series_name             VARCHAR(200),
    series_part             INT,
    series_next             VARCHAR(200),
    duration_sec            DOUBLE,
    fps                     INT,
    width                   INT,
    height                  INT,
    cover_time_sec          DOUBLE,
    cover_kind              VARCHAR(30),
    cta_keyword             VARCHAR(100),
    cta_placement           VARCHAR(300),
    genes_json              TEXT,
    beats_json              TEXT,
    critic_prediction_json  TEXT,
    imported_at             TIMESTAMP(6) NOT NULL,
    linked_at               TIMESTAMP(6),
    match_method            VARCHAR(20),
    CONSTRAINT fk_manifest_account FOREIGN KEY (account_id) REFERENCES ig_account(id),
    CONSTRAINT fk_manifest_reel    FOREIGN KEY (reel_id)    REFERENCES ig_reel(id)
);

-- Section 1 & 2: new ig_reel columns
ALTER TABLE ig_reel
    ADD COLUMN IF NOT EXISTS duration_source       VARCHAR(20)  DEFAULT 'manual',
    ADD COLUMN IF NOT EXISTS media_url             VARCHAR(2000),
    ADD COLUMN IF NOT EXISTS cta_keyword           VARCHAR(100),
    ADD COLUMN IF NOT EXISTS cta_placement         VARCHAR(300),
    ADD COLUMN IF NOT EXISTS cover_kind            VARCHAR(30),
    ADD COLUMN IF NOT EXISTS series_name           VARCHAR(200),
    ADD COLUMN IF NOT EXISTS series_part           INT,
    ADD COLUMN IF NOT EXISTS series_next           VARCHAR(200),
    ADD COLUMN IF NOT EXISTS followers_at_post     BIGINT;

-- Section 2: change duration_sec from INT to DOUBLE (MySQL allows ALTER COLUMN type)
ALTER TABLE ig_reel MODIFY COLUMN duration_sec DOUBLE;

-- Section 3: new ig_reel_snapshot columns
ALTER TABLE ig_reel_snapshot
    ADD COLUMN IF NOT EXISTS follows              BIGINT,
    ADD COLUMN IF NOT EXISTS profile_visits       BIGINT,
    ADD COLUMN IF NOT EXISTS follows_estimated    BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS cta_comments         BIGINT,
    ADD COLUMN IF NOT EXISTS cta_rate             DOUBLE;

-- Section 1: new reel_genome columns (new manifest genes)
ALTER TABLE reel_genome
    ADD COLUMN IF NOT EXISTS format              VARCHAR(30),
    ADD COLUMN IF NOT EXISTS ending              VARCHAR(50),
    ADD COLUMN IF NOT EXISTS post_slot           VARCHAR(20),
    ADD COLUMN IF NOT EXISTS answer_card_at_pct  INT,
    ADD COLUMN IF NOT EXISTS gene_sources        TEXT;

-- Section 4: based_on_hours_actual on analysis_report
ALTER TABLE analysis_report
    ADD COLUMN IF NOT EXISTS based_on_hours_actual DOUBLE;
