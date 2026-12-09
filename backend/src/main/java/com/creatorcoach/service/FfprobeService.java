package com.creatorcoach.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Section 2 — runs {@code ffprobe} to extract video duration.
 * Never throws; returns {@code Optional.empty()} on any failure so callers stay safe
 * inside a transaction.
 */
@Service
public class FfprobeService {

    private static final Logger log = LoggerFactory.getLogger(FfprobeService.class);
    private static final int TIMEOUT_SEC = 30;

    /**
     * Probes a URL directly (no download needed — ffprobe reads just enough HTTP bytes to
     * find the codec headers). Returns duration in seconds, or empty on error.
     */
    public Optional<Double> probeDuration(String url) {
        if (url == null || url.isBlank()) return Optional.empty();
        return runFfprobe(url);
    }

    /**
     * Probes a local file. The file is NOT deleted by this method — caller is responsible.
     */
    public Optional<Double> probeDuration(Path file) {
        if (file == null || !Files.exists(file)) return Optional.empty();
        return runFfprobe(file.toAbsolutePath().toString());
    }

    private Optional<Double> runFfprobe(String input) {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "ffprobe",
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "csv=p=0",
                    input);
            pb.redirectErrorStream(true);
            Process p = pb.start();

            String output;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                output = r.readLine();
            }
            boolean finished = p.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                log.warn("ffprobe timed out for {}", abbreviated(input));
                return Optional.empty();
            }
            if (output == null || output.isBlank()) return Optional.empty();
            double duration = Double.parseDouble(output.trim());
            if (duration <= 0) return Optional.empty();
            return Optional.of(Math.round(duration * 100.0) / 100.0); // 2 decimal places
        } catch (NumberFormatException e) {
            log.debug("ffprobe non-numeric output for {}", abbreviated(input));
            return Optional.empty();
        } catch (Exception e) {
            log.warn("ffprobe failed for {}: {}", abbreviated(input), e.getMessage());
            return Optional.empty();
        }
    }

    /** Higher source wins. Returns true if the new source beats the existing one. */
    public static boolean sourceBetter(String existingSource, String candidateSource) {
        return rank(candidateSource) > rank(existingSource);
    }

    private static int rank(String source) {
        if (source == null) return 0;
        return switch (source) {
            case "ffprobe"  -> 3;
            case "manifest" -> 2;
            case "manual"   -> 1;
            default         -> 0;
        };
    }

    private static String abbreviated(String s) {
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }
}
