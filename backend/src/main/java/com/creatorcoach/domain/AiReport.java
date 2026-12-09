package com.creatorcoach.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "ai_report", indexes = @Index(name = "idx_report_reel_created", columnList = "reel_id, created_at"))
@Getter
@Setter
@NoArgsConstructor
public class AiReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    /** 0-100. */
    @Column(name = "overall_score")
    private Integer overallScore;

    @Column(length = 2000)
    private String summary;

    /** JSON array of {title, detail}. */
    @Column(name = "strong_points", columnDefinition = "TEXT")
    private String strongPointsJson;

    /** JSON array of {title, detail}. */
    @Column(name = "weak_points", columnDefinition = "TEXT")
    private String weakPointsJson;

    @Column(name = "next_action", length = 2000)
    private String nextAction;

    /** "ai" or "rules". */
    @Column(length = 16, nullable = false)
    private String source;

    @Column(length = 100)
    private String model;

    /** Hours since post of the snapshot the report was based on. */
    @Column(name = "based_on_hours")
    private Double basedOnHours;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
