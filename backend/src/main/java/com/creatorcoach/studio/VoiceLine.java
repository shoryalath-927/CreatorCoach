package com.creatorcoach.studio;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One spoken line. Its slot starts at scene start + offset (or an absolute start) and runs until the
 * next line or the end of its scene. Spoken by Sarvam TTS or by an uploaded own-voice clip.
 */
@Entity
@Table(name = "voice_line", indexes = @Index(name = "idx_line_project", columnList = "project_id, position"))
@Getter
@Setter
@NoArgsConstructor
public class VoiceLine {

    public enum Source { TTS, UPLOAD }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id")
    private ReelProject project;

    @Column(nullable = false)
    private int position;

    @Column(name = "scene_index")
    private Integer sceneIndex;

    @Column(name = "offset_sec")
    private Double offsetSec;

    @Column(name = "start_sec")
    private Double startSec;

    @Column(name = "end_sec")
    private Double endSec;

    /** What TTS speaks: Hindi in Devanagari, tech words in English. */
    @Column(columnDefinition = "TEXT")
    private String text;

    /** On-screen caption (usually Roman Hinglish). Falls back to text. */
    @Column(columnDefinition = "TEXT")
    private String caption;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Source source = Source.TTS;

    @Column(name = "upload_file_id", length = 64)
    private String uploadFileId;

    @Column(name = "upload_name", length = 200)
    private String uploadName;

    @Column(name = "upload_duration_sec")
    private Double uploadDurationSec;
}
