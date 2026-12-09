package com.creatorcoach.feedback.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "feedback_rule")
@Getter
@Setter
@NoArgsConstructor
public class FeedbackRule {

    /** Rule ID, e.g. R-001. */
    @Id
    @Column(length = 10)
    private String id;

    /** hook | hold | value | discovery | process */
    @Column(nullable = false, length = 20)
    private String stage;

    /** hard | soft | process | keep */
    @Column(name = "rule_type", nullable = false, length = 20)
    private String ruleType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String statement;

    /** SpEL expression evaluated over {genome, metrics, account}. */
    @Column(name = "check_expr", nullable = false, columnDefinition = "TEXT")
    private String checkExpr;

    /** JSON: {"gene":"...", "set":"..."} or null for keep/process rules. */
    @Column(name = "fix_json", columnDefinition = "TEXT")
    private String fixJson;

    /** Incremented when a reel obeyed the rule AND beat the benchmark on its metric. */
    @Column(nullable = false)
    private int support = 0;

    /** Incremented when a reel obeyed the rule but missed the benchmark. */
    @Column(name = "against_count", nullable = false)
    private int againstCount = 0;

    /** support / (support + against + 2). Bayesian smoothed. */
    @Column(nullable = false)
    private double confidence = 0.33;

    /** hypothesis → confirmed (≥0.7, ≥4 tests) | retired (≤0.3, ≥4 tests) */
    @Column(nullable = false, length = 20)
    private String status = "hypothesis";

    @Column(name = "created_from_reel", length = 100)
    private String createdFromReel;

    // ── Bayesian prior fields (v2) ────────────────────────────────────────

    /** Gene this rule governs, e.g. hook_type, first_frame_density. */
    @Column(length = 50)
    private String gene;

    /** JSON array of compliant gene values, e.g. ["conflict_first","result_first"]. */
    @Column(name = "compliant_values", columnDefinition = "TEXT")
    private String compliantValues;

    /** PASS_3S | AVG_WATCH_RATIO | SAVE_RATE | SHARE_RATE | VIEWS_24H */
    @Column(name = "target_metric", length = 30)
    private String targetMetric;

    /** Prior belief that complying beats non-complying (0–1). */
    @Column(name = "prior_mean")
    private double priorMean = 0.65;

    /** Pseudo-count: 2=weak advice, 6=strong research. */
    @Column(name = "prior_strength")
    private int priorStrength = 3;

    /** True → always BLOCK regardless of evidence. */
    @Column(nullable = false, columnDefinition = "boolean not null default false")
    private boolean hard = false;
}
