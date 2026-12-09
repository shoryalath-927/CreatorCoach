package com.creatorcoach.feedback.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Per-gene Bayesian statistics.
 * Rates (save_rate, share_rate): Beta(alpha, beta) posterior.
 * Skip/watch: Normal tracked via meanDelta/varDelta (Welford online update).
 */
@Entity
@Table(name = "gene_stat",
        uniqueConstraints = @UniqueConstraint(name = "uq_gene_option", columnNames = {"gene", "option_value"}))
@Getter
@Setter
@NoArgsConstructor
public class GeneStat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 50)
    private String gene;

    @Column(name = "option_value", nullable = false, length = 100)
    private String optionValue;

    /** Number of reels that used this gene option. */
    @Column(nullable = false)
    private int n = 0;

    /** Running mean of (reel_score - benchmark_score). */
    @Column(name = "mean_delta", nullable = false)
    private double meanDelta = 0.0;

    /** Running variance (Welford M2 / n). */
    @Column(name = "var_delta", nullable = false)
    private double varDelta = 0.0;

    /** Beta posterior alpha (wins + 1). */
    @Column(name = "alpha_param", nullable = false)
    private double alphaParam = 1.0;

    /** Beta posterior beta (losses + 1). */
    @Column(name = "beta_param", nullable = false)
    private double betaParam = 1.0;
}
