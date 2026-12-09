package com.creatorcoach.studio;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** A render or voice job running on the Python worker, mirrored here so the UI survives restarts. */
@Entity
@Table(name = "render_job", indexes = @Index(name = "idx_job_project", columnList = "project_id, created_at"))
@Getter
@Setter
@NoArgsConstructor
public class RenderJob {

    public enum Type { RENDER, VOICE }

    public enum Status {
        QUEUED, RUNNING, DONE, FAILED;

        public boolean terminal() {
            return this == DONE || this == FAILED;
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id")
    private ReelProject project;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Type type;

    @Column(name = "worker_job_id", nullable = false, length = 64)
    private String workerJobId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Status status = Status.QUEUED;

    @Column(nullable = false)
    private int progress;

    /** Worker file id of the main output: preview mp4 (RENDER) or final mp4 (VOICE). */
    @Column(name = "output_path", length = 64)
    private String outputPath;

    /** Full worker result (file ids, scene timeline, per-line fit info). */
    @Column(name = "result_json", columnDefinition = "TEXT")
    private String resultJson;

    @Column(name = "warnings_json", columnDefinition = "TEXT")
    private String warningsJson;

    @Column(columnDefinition = "TEXT")
    private String error;

    /** SHA-256 of the storyboard this job rendered; tells the UI when a render is out of date. */
    @Column(name = "storyboard_sha", length = 64)
    private String storyboardSha;

    /** For VOICE jobs: the RENDER job whose video was voiced. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_job_id")
    private RenderJob parentJob;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "finished_at")
    private Instant finishedAt;
}
