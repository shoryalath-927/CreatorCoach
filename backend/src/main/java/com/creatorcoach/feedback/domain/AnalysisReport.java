package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Structured card-JSON report produced by the feedback loop analysis job.
 * One row per reel per checkpoint (24h / 72h / 168h).
 */
@Entity
@Table(name = "analysis_report",
        uniqueConstraints = @UniqueConstraint(name = "uq_analysis_reel_hours", columnNames = {"reel_id", "hours"}))
@Getter
@Setter
@NoArgsConstructor
public class AnalysisReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    /** 24 | 72 | 168 */
    @Column(nullable = false)
    private int hours;

    @Column(name = "report_json", nullable = false, columnDefinition = "TEXT")
    private String reportJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /**
     * Section 4: actual age of the snapshot used to build this report.
     * Differs from {@code hours} when a report is recomputed at 48 h using 24 h data.
     */
    @Column(name = "based_on_hours_actual")
    private Double basedOnHoursActual;
}
