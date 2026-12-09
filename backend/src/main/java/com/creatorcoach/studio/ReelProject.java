package com.creatorcoach.studio;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** A reel being built in Reel Studio: storyboard (JSON data, rendered by the worker) + voice settings. */
@Entity
@Table(name = "reel_project")
@Getter
@Setter
@NoArgsConstructor
public class ReelProject {

    public enum Status { DRAFT, RENDERING, RENDERED, VOICING, READY, FAILED, POSTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    /** Storyboard JSON as validated by the render worker. */
    @Column(name = "storyboard_json", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String storyboardJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.DRAFT;

    /** Which Instagram account this reel is for. Optional until it is linked to a posted reel. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id")
    private IgAccount account;

    /** The posted Instagram reel this project became, so Creator Coach can analyse it. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "linked_reel_id")
    private IgReel linkedReel;

    @Column(name = "template_id", length = 32)
    private String templateId;

    @Column(name = "captions_enabled", nullable = false)
    private boolean captionsEnabled = true;

    @Column(name = "voice_speaker", length = 32)
    private String voiceSpeaker;

    @Column(name = "voice_pace")
    private Double voicePace;

    /** File ID of an uploaded source video (alternative to storyboard rendering). */
    @Column(name = "source_video_file_id", length = 64)
    private String sourceVideoFileId;

    @Column(name = "source_video_duration_sec")
    private Double sourceVideoDurationSec;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
        if (createdAt == null) createdAt = updatedAt;
    }
}
