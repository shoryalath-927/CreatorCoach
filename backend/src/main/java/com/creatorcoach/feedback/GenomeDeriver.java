package com.creatorcoach.feedback;

import com.creatorcoach.feedback.domain.ReelGenome;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Derives genome genes from a storyboard JSON + voice lines.
 * Hook type and topic are NOT derived here — they are tagged by the LLM or set manually.
 * This fills everything that can be computed deterministically.
 *
 * Expected storyboard shape (render-worker contract):
 *   { "scenes": [ { "type": "hook|compare|build|fail|answer|outro|...",
 *                   "duration": 3.5,
 *                   "elements": [ { "kind": "text|image|video|shape", ... } ] } ] }
 */
@Component
public class GenomeDeriver {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    /** Merges derived genes into an existing genome (never overwrites non-null user-set fields). */
    public void derive(ReelGenome g, JsonNode storyboard, List<JsonNode> voiceLines, Instant postedAt) {
        JsonNode scenes = storyboard.path("scenes");
        if (!scenes.isArray() || scenes.isEmpty()) return;

        // ── length ────────────────────────────────────────────────────────
        double totalSec = 0;
        for (JsonNode s : scenes) totalSec += s.path("duration").asDouble(0);
        if (g.getLengthSec() == null && totalSec > 0) {
            g.setLengthSec(totalSec);
            g.setLengthBucket(lengthBucket(totalSec));
        }

        // ── first_frame_density ───────────────────────────────────────────
        if (g.getFirstFrameDensity() == null) {
            g.setFirstFrameDensity(firstFrameDensity(scenes.get(0)));
        }

        // ── cover_frame ───────────────────────────────────────────────────
        if (g.getCoverFrame() == null) {
            g.setCoverFrame(coverFrame(scenes, totalSec));
        }

        // ── payoff position (scene of type "answer" or "payoff") ──────────
        if (g.getPayoffPosition() == null) {
            double cumSec = 0;
            for (JsonNode s : scenes) {
                String type = s.path("type").asText("");
                if (type.contains("answer") || type.contains("payoff") || type.contains("reveal")) {
                    if (totalSec > 0) {
                        g.setPayoffSec(cumSec);
                        g.setPayoffPosition(cumSec / totalSec);
                    }
                    break;
                }
                cumSec += s.path("duration").asDouble(0);
            }
        }

        // ── setup_share: scenes before first "build" or "concept" scene ───
        if (g.getSetupShare() == null) {
            double setupSec = 0;
            for (JsonNode s : scenes) {
                String type = s.path("type").asText("").toLowerCase();
                if (type.contains("hook") || type.contains("setup") || type.contains("problem")) {
                    setupSec += s.path("duration").asDouble(0);
                } else break;
            }
            if (totalSec > 0) g.setSetupShare(setupSec / totalSec);
        }

        // ── concepts_per_reel: heuristic — number of distinct concept scene groups ─
        if (g.getConceptsPerReel() == null) {
            int concepts = countConceptGroups(scenes);
            if (concepts > 0) g.setConceptsPerReel(Math.min(concepts, 3));
        }

        // ── voice_pace_wps ────────────────────────────────────────────────
        if (g.getVoicePaceWps() == null && voiceLines != null && !voiceLines.isEmpty() && totalSec > 0) {
            int words = 0;
            for (JsonNode vl : voiceLines) {
                String text = vl.path("text").asText("");
                words += text.isBlank() ? 0 : text.trim().split("\\s+").length;
            }
            if (words > 0) g.setVoicePaceWps(words / totalSec);
        }

        // ── max_hold_sec: longest scene with no motion ────────────────────
        if (g.getMaxHoldSec() == null) {
            double maxHold = 0;
            for (JsonNode s : scenes) {
                String type = s.path("type").asText("").toLowerCase();
                // "card" and "answer" scenes are typically still
                if (type.contains("card") || type.contains("answer") || type.contains("text")) {
                    maxHold = Math.max(maxHold, s.path("duration").asDouble(0));
                }
            }
            if (maxHold > 0) g.setMaxHoldSec(maxHold);
        }

        // ── post time (IST) ───────────────────────────────────────────────
        if (postedAt != null && g.getPostHourIst() == null) {
            ZonedDateTime zdt = postedAt.atZone(IST);
            g.setPostHourIst(zdt.getHour());
            g.setWeekday(zdt.getDayOfWeek().name().substring(0, 3));
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private String firstFrameDensity(JsonNode scene) {
        boolean hasText = hasElement(scene, "text");
        boolean hasVisual = hasElement(scene, "image") || hasElement(scene, "video") || hasElement(scene, "shape");
        if (hasText && hasVisual) return "text+visual";
        if (hasText) return "text_only";
        return "empty";
    }

    private boolean hasElement(JsonNode scene, String kind) {
        JsonNode els = scene.path("elements");
        if (!els.isArray()) return false;
        for (JsonNode e : els) if (kind.equals(e.path("kind").asText())) return true;
        return false;
    }

    private String coverFrame(JsonNode scenes, double totalSec) {
        // Cover is marked via a "cover" flag on the scene, or falls back to position heuristic
        double cumSec = 0;
        for (JsonNode s : scenes) {
            if (s.path("cover").asBoolean(false)) {
                if (totalSec <= 0) return "hook";
                double pos = cumSec / totalSec;
                if (pos < 0.2) return "hook";
                if (pos > 0.8) return "end";
                return "mid";
            }
            cumSec += s.path("duration").asDouble(0);
        }
        // No explicit cover: default to hook frame (what the spec recommends)
        return "hook";
    }

    private int countConceptGroups(JsonNode scenes) {
        // Each "concept" or "explain" scene starts a new concept group
        List<String> groups = new ArrayList<>();
        for (JsonNode s : scenes) {
            String type = s.path("type").asText("").toLowerCase();
            if (type.contains("concept") || type.contains("explain") || type.contains("compare") || type.contains("build")) {
                if (groups.isEmpty() || !groups.get(groups.size() - 1).equals(type)) groups.add(type);
            }
        }
        return Math.max(1, groups.size());
    }

    public static String lengthBucket(double sec) {
        if (sec <= 20) return "<=20s";
        if (sec <= 35) return "21-35s";
        if (sec <= 50) return "36-50s";
        if (sec <= 75) return "51-75s";
        return ">75s";
    }
}
