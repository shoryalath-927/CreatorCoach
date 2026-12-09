package com.creatorcoach.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * One reading of a reel's metrics at a point in time. Null means Instagram returned no value.
 */
@Entity
@Table(name = "ig_reel_snapshot", indexes = @Index(name = "idx_snapshot_reel_taken", columnList = "reel_id, taken_at"))
@Getter
@Setter
@NoArgsConstructor
public class IgReelSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    @Column(name = "taken_at", nullable = false)
    private Instant takenAt;

    @Column(name = "hours_since_post", nullable = false)
    private double hoursSincePost;

    private Long views;
    private Long reach;
    private Long likes;
    private Long comments;
    private Long shares;
    private Long saved;
    private Long reposts;

    @Column(name = "avg_watch_time_ms")
    private Long avgWatchTimeMs;

    /** Percentage (0-100) of views that skipped within the first 3 seconds. */
    @Column(name = "skip_rate")
    private Double skipRate;

    // ── Section 3: new metrics ────────────────────────────────────────────

    /** Net new follows attributable to this reel. Null if API didn't return it. */
    private Long follows;

    @Column(name = "profile_visits")
    private Long profileVisits;

    /** True when follows is an estimated account-delta rather than a direct API value. */
    @Column(name = "follows_estimated", nullable = false,
            columnDefinition = "boolean not null default false")
    private boolean followsEstimated = false;

    /** Count of comments whose text matches the reel's ctaKeyword (word-boundary, case-insensitive). */
    @Column(name = "cta_comments")
    private Long ctaComments;

    /** ctaComments / reach × 100 (percentage). */
    @Column(name = "cta_rate")
    private Double ctaRate;
}
