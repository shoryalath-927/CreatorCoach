package com.creatorcoach.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Section 2 — FfprobeService: duration probing and source-priority logic.
 */
class FfprobeServiceTest {

    private final FfprobeService service = new FfprobeService();

    @Test
    void probeDuration_nullUrl_returnsEmpty() {
        assertThat(service.probeDuration((String) null)).isEmpty();
    }

    @Test
    void probeDuration_blankUrl_returnsEmpty() {
        assertThat(service.probeDuration("   ")).isEmpty();
    }

    @Test
    void probeDuration_nonExistentFile_returnsEmpty(@TempDir Path dir) {
        assertThat(service.probeDuration(dir.resolve("missing.mp4"))).isEmpty();
    }

    @Test
    void probeDuration_invalidUrl_returnsEmpty() {
        // Not a real video — ffprobe will fail and we swallow the error
        Optional<Double> result = service.probeDuration("http://localhost:0/not_a_video.mp4");
        assertThat(result).isEmpty();
    }

    @Test
    void probeDuration_nonVideoFile_returnsEmpty(@TempDir Path dir) throws IOException {
        Path fake = dir.resolve("fake.mp4");
        Files.writeString(fake, "this is not a video");
        Optional<Double> result = service.probeDuration(fake);
        assertThat(result).isEmpty(); // ffprobe returns no parseable duration
    }

    // ── sourceBetter priority tests ───────────────────────────────────────

    @Test
    void sourceBetter_ffprobeBeatsManual() {
        assertThat(FfprobeService.sourceBetter("manual",  "ffprobe")).isTrue();
    }

    @Test
    void sourceBetter_ffprobeBeatsManifest() {
        assertThat(FfprobeService.sourceBetter("manifest", "ffprobe")).isTrue();
    }

    @Test
    void sourceBetter_manifestBeatsManual() {
        assertThat(FfprobeService.sourceBetter("manual", "manifest")).isTrue();
    }

    @Test
    void sourceBetter_manualDoesNotBeatManifest() {
        assertThat(FfprobeService.sourceBetter("manifest", "manual")).isFalse();
    }

    @Test
    void sourceBetter_sameSource_isFalse() {
        assertThat(FfprobeService.sourceBetter("ffprobe", "ffprobe")).isFalse();
    }

    @Test
    void sourceBetter_nullExisting_candidateWins() {
        assertThat(FfprobeService.sourceBetter(null, "manual")).isTrue();
        assertThat(FfprobeService.sourceBetter(null, "ffprobe")).isTrue();
    }
}
