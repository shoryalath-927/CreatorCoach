-- Feedback loop: creative genome, rulebook, evidence, analysis reports, gene stats, briefs.

-- Creative genome: one row per reel, 12 genes extracted from the storyboard.
-- hook_type and topic are tagged by the LLM; the rest are derived from scene data.
CREATE TABLE reel_genome (
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    reel_id              BIGINT      NOT NULL UNIQUE,
    hook_type            VARCHAR(50),          -- question_setup|conflict_first|bold_claim|result_first|myth_bust
    first_frame_density  VARCHAR(30),          -- empty|text_only|text+visual
    length_sec           DOUBLE,
    length_bucket        VARCHAR(20),          -- <=20s|21-35s|36-50s|51-75s|>75s
    setup_share          DOUBLE,               -- fraction of length before first concrete visual
    payoff_position      DOUBLE,               -- fraction of length where most saveable moment starts
    payoff_sec           DOUBLE,               -- absolute second
    concepts_per_reel    INT,                  -- 1|2|3+
    analogy              VARCHAR(30),          -- none|everyday|desi_story
    share_trigger        VARCHAR(50),          -- none|tag_a_friend|send_to_someone
    voice_pace_wps       DOUBLE,               -- words per second after speed-up
    max_hold_sec         DOUBLE,               -- longest still scene in seconds
    cover_frame          VARCHAR(10),          -- hook|mid|end
    post_hour_ist        INT,                  -- 0-23
    weekday              VARCHAR(10),          -- Mon…Sun
    topic                VARCHAR(100),
    has_concrete_visual  BOOLEAN,              -- cubes, red failure screen, etc.
    has_answer_card      BOOLEAN,              -- ready interview answer shown as card
    CONSTRAINT fk_genome_reel FOREIGN KEY (reel_id) REFERENCES ig_reel(id)
);

-- Rulebook: every rule starts as a hypothesis (confidence 0.33).
-- support/against are NEVER reset by the YAML loader; they accumulate from evidence.
-- rule_type: hard|soft|process|keep
CREATE TABLE feedback_rule (
    id               VARCHAR(10)  PRIMARY KEY,   -- R-001 … R-NNN
    stage            VARCHAR(20)  NOT NULL,       -- hook|hold|value|discovery|process
    rule_type        VARCHAR(20)  NOT NULL,       -- hard|soft|process|keep
    statement        TEXT         NOT NULL,
    check_expr       TEXT         NOT NULL,       -- SpEL over {genome, metrics, account}
    fix_json         TEXT,                        -- {"gene":"...", "set":"..."} or null for keep/process
    support          INT          NOT NULL DEFAULT 0,
    against_count    INT          NOT NULL DEFAULT 0,
    confidence       DOUBLE       NOT NULL DEFAULT 0.33,
    status           VARCHAR(20)  NOT NULL DEFAULT 'hypothesis',  -- hypothesis|confirmed|retired
    created_from_reel VARCHAR(100)
);

-- Evidence recorded after each 24h analysis: did the reel obey this rule and did it beat the benchmark?
CREATE TABLE rule_evidence (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    rule_id       VARCHAR(10) NOT NULL,
    reel_id       BIGINT      NOT NULL,
    fired         BOOLEAN     NOT NULL,   -- rule check_expr returned true (rule was violated)
    obeyed        BOOLEAN     NOT NULL,   -- reel followed the rule's prescription
    metric_before DOUBLE,                 -- metric value at the relevant stage before fix
    metric_after  DOUBLE,                 -- metric value after (at analysis time)
    outcome       INT         NOT NULL,   -- +1 obeyed+beat | -1 obeyed+missed | 0 not applicable
    CONSTRAINT fk_evidence_rule FOREIGN KEY (rule_id) REFERENCES feedback_rule(id),
    CONSTRAINT fk_evidence_reel FOREIGN KEY (reel_id) REFERENCES ig_reel(id)
);

-- Critic predictions stored when a reel is marked as posted (before real data arrives).
CREATE TABLE critic_prediction (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    reel_id       BIGINT      NOT NULL,
    stage         VARCHAR(20) NOT NULL,   -- skip|completion|save_rate|share_rate|score
    predicted     DOUBLE,
    model_version VARCHAR(50),
    CONSTRAINT fk_prediction_reel FOREIGN KEY (reel_id) REFERENCES ig_reel(id)
);

-- Structured card-JSON analysis report (the audience feedback loop).
-- hours: 24|72|168 (7d). One row per reel per checkpoint; uq ensures idempotency.
CREATE TABLE analysis_report (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    reel_id     BIGINT    NOT NULL,
    hours       INT       NOT NULL,
    report_json TEXT      NOT NULL,   -- full card JSON matching the schema in the spec
    created_at  TIMESTAMP NOT NULL,
    CONSTRAINT uq_analysis_reel_hours UNIQUE (reel_id, hours),
    CONSTRAINT fk_analysis_reel FOREIGN KEY (reel_id) REFERENCES ig_reel(id)
);

-- Per-gene Bayesian statistics. Beta posteriors for rates; Normal (mean/var) for skip/watch.
-- alpha_param and beta_param track the Beta(alpha, beta) posterior for binary outcomes.
CREATE TABLE gene_stat (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    gene         VARCHAR(50)  NOT NULL,
    option_value VARCHAR(100) NOT NULL,
    n            INT          NOT NULL DEFAULT 0,
    mean_delta   DOUBLE       NOT NULL DEFAULT 0.0,  -- running mean of (score - benchmark)
    var_delta    DOUBLE       NOT NULL DEFAULT 0.0,  -- running variance
    alpha_param  DOUBLE       NOT NULL DEFAULT 1.0,  -- Beta prior alpha
    beta_param   DOUBLE       NOT NULL DEFAULT 1.0,  -- Beta prior beta
    CONSTRAINT uq_gene_option UNIQUE (gene, option_value)
);

-- Next-reel briefs. status: draft (pending human approval) | approved | used.
CREATE TABLE brief (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    base_reel_id BIGINT,
    genome_json  TEXT        NOT NULL,   -- full genome the generator should target
    changed_json TEXT,                   -- diff vs base reel genome
    testing_gene VARCHAR(50),            -- exactly one gene being explored (Thompson sample)
    hook_options TEXT,                   -- JSON array of 3 hook line candidates
    status       VARCHAR(20) NOT NULL DEFAULT 'draft',
    created_at   TIMESTAMP   NOT NULL,
    CONSTRAINT fk_brief_base_reel FOREIGN KEY (base_reel_id) REFERENCES ig_reel(id)
);
