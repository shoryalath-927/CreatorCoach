-- Rulebook v2: per-account Bayesian rule states and audit trail.

ALTER TABLE feedback_rule
    ADD COLUMN IF NOT EXISTS gene              VARCHAR(50),
    ADD COLUMN IF NOT EXISTS compliant_values  TEXT,
    ADD COLUMN IF NOT EXISTS target_metric     VARCHAR(30),
    ADD COLUMN IF NOT EXISTS prior_mean        DOUBLE NOT NULL DEFAULT 0.65,
    ADD COLUMN IF NOT EXISTS prior_strength    INT    NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS hard              BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE IF NOT EXISTS rule_state (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    rule_id          VARCHAR(10)  NOT NULL,
    account_id       BIGINT       NOT NULL,
    alpha            DOUBLE       NOT NULL DEFAULT 1.0,
    beta             DOUBLE       NOT NULL DEFAULT 1.0,
    alpha_n          DOUBLE       NOT NULL DEFAULT 1.0,
    beta_n           DOUBLE       NOT NULL DEFAULT 1.0,
    n_compliant      INT          NOT NULL DEFAULT 0,
    n_non_compliant  INT          NOT NULL DEFAULT 0,
    confidence       DOUBLE       NOT NULL DEFAULT 0.5,
    status           VARCHAR(20)  NOT NULL DEFAULT 'HYPOTHESIS',
    version          INT          NOT NULL DEFAULT 0,
    updated_at       TIMESTAMP    NOT NULL,
    CONSTRAINT uq_rule_state    UNIQUE (rule_id, account_id),
    CONSTRAINT fk_rs_rule       FOREIGN KEY (rule_id)    REFERENCES feedback_rule(id),
    CONSTRAINT fk_rs_account    FOREIGN KEY (account_id) REFERENCES ig_account(id)
);

CREATE TABLE IF NOT EXISTS rule_change (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id       BIGINT       NOT NULL,
    rule_id          VARCHAR(10)  NOT NULL,
    from_status      VARCHAR(20),
    to_status        VARCHAR(20)  NOT NULL,
    from_confidence  DOUBLE,
    to_confidence    DOUBLE       NOT NULL,
    reason           TEXT         NOT NULL,
    reel_id          BIGINT,
    created_at       TIMESTAMP    NOT NULL,
    approved_by      VARCHAR(100),
    CONSTRAINT fk_rc_rule       FOREIGN KEY (rule_id)    REFERENCES feedback_rule(id),
    CONSTRAINT fk_rc_account    FOREIGN KEY (account_id) REFERENCES ig_account(id),
    CONSTRAINT fk_rc_reel       FOREIGN KEY (reel_id)    REFERENCES ig_reel(id)
);

ALTER TABLE brief ADD COLUMN IF NOT EXISTS topic VARCHAR(100);
