package com.creatorcoach.feedback;

import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.domain.AnalysisReport;
import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.service.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Compares the current reel's 24h analysis against:
 *  - the previous reel's findings (what rules are now fixed / still broken / new)
 *  - topic-level median metrics (how this reel did vs the creator's own history on the same topic)
 *
 * This powers the "How did you do?" improvement card shown after a new reel syncs.
 */
@Service
public class ImprovementService {

    public record RuleDelta(String ruleId, String statement, String severity,
                            String status   // "fixed" | "still_broken" | "new" | "ok"
    ) {}

    public record MetricDelta(String stage, Double prev, Double current, Double delta, String trend) {}

    public record ImprovementReport(
            Long reelId,
            Long prevReelId,       // null = first reel
            int scoreDelta,        // current score - previous score (null if no previous)
            List<RuleDelta> rules,
            List<MetricDelta> metrics,
            String summary         // one-liner for the compact card
    ) {}

    private final IgReelRepository reels;
    private final AnalysisReportRepository reports;
    private final ObjectMapper json;

    public ImprovementService(IgReelRepository reels, AnalysisReportRepository reports, ObjectMapper json) {
        this.reels = reels;
        this.reports = reports;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public ImprovementReport compare(Long reelId) {
        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));

        AnalysisReport current = reports.findByReelIdAndHours(reelId, 24)
                .orElse(null);
        if (current == null) {
            current = reports.findByReelId(reelId).stream()
                    .max(Comparator.comparingInt(AnalysisReport::getHours))
                    .orElseThrow(() -> new NotFoundException("No analysis report for this reel yet"));
        }

        // Find previous reel for the same account
        List<IgReel> prevReels = reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                reel.getAccount().getId(), reelId, PageRequest.of(0, 1));

        IgReel prev = prevReels.isEmpty() ? null : prevReels.get(0);
        AnalysisReport prevReport = prev == null ? null
                : reports.findByReelId(prev.getId()).stream()
                        .max(Comparator.comparingInt(AnalysisReport::getHours))
                        .orElse(null);

        try {
            JsonNode curCard  = json.readTree(current.getReportJson());
            JsonNode prevCard = prevReport != null ? json.readTree(prevReport.getReportJson()) : null;

            List<RuleDelta> rules = compareRules(curCard, prevCard);
            List<MetricDelta> metrics = compareMetrics(curCard, prevCard);
            int curScore  = curCard.path("verdict").path("score").asInt(0);
            int prevScore = prevCard != null ? prevCard.path("verdict").path("score").asInt(0) : curScore;

            String summary = buildSummary(rules, curScore - prevScore, prev == null);

            return new ImprovementReport(reelId, prev == null ? null : prev.getId(),
                    prev == null ? 0 : curScore - prevScore, rules, metrics, summary);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse analysis reports", e);
        }
    }

    // ── rule comparison ───────────────────────────────────────────────────

    private List<RuleDelta> compareRules(JsonNode cur, JsonNode prev) {
        Map<String, String[]> curFixes   = extractFixes(cur);
        Map<String, String[]> prevFixes  = prev != null ? extractFixes(prev) : Map.of();

        List<RuleDelta> out = new ArrayList<>();

        // Rules fixed: were in prev findings, not in current
        for (var e : prevFixes.entrySet()) {
            if (!curFixes.containsKey(e.getKey())) {
                out.add(new RuleDelta(e.getKey(), e.getValue()[0], e.getValue()[1], "fixed"));
            }
        }
        // Still broken: in both
        for (var e : curFixes.entrySet()) {
            if (prevFixes.containsKey(e.getKey())) {
                out.add(new RuleDelta(e.getKey(), e.getValue()[0], e.getValue()[1], "still_broken"));
            } else {
                // New violation
                out.add(new RuleDelta(e.getKey(), e.getValue()[0], e.getValue()[1], "new"));
            }
        }

        // Sort: fixed first, then still_broken, then new
        out.sort(Comparator.comparing(r -> switch (r.status()) {
            case "fixed" -> 0; case "still_broken" -> 1; default -> 2;
        }));
        return out;
    }

    private Map<String, String[]> extractFixes(JsonNode card) {
        Map<String, String[]> map = new LinkedHashMap<>();
        for (JsonNode f : card.path("fixes")) {
            String id  = f.path("rule").asText();
            String sev = f.path("severity").asText();
            String fix = f.path("fix").asText("");
            map.put(id, new String[]{fix, sev});
        }
        return map;
    }

    // ── metric comparison ─────────────────────────────────────────────────

    private List<MetricDelta> compareMetrics(JsonNode cur, JsonNode prev) {
        Map<String, Double> curMetrics  = extractMetrics(cur);
        Map<String, Double> prevMetrics = prev != null ? extractMetrics(prev) : Map.of();

        List<MetricDelta> out = new ArrayList<>();
        for (var e : curMetrics.entrySet()) {
            Double prevVal = prevMetrics.get(e.getKey());
            Double delta   = prevVal != null ? e.getValue() - prevVal : null;
            String trend   = delta == null ? "first" : (delta > 0.005 ? "up" : delta < -0.005 ? "down" : "flat");
            // For skip rate, lower is better — flip trend
            if ("passed_3s".equals(e.getKey()) || "skip".equals(e.getKey())) {
                trend = "first".equals(trend) ? trend : ("up".equals(trend) ? "down" : "up".equals(trend) ? "up" : "flat");
            }
            out.add(new MetricDelta(e.getKey(), prevVal, e.getValue(), delta, trend));
        }
        return out;
    }

    private Map<String, Double> extractMetrics(JsonNode card) {
        Map<String, Double> map = new LinkedHashMap<>();
        for (JsonNode s : card.path("funnel")) {
            String stage = s.path("stage").asText();
            if (!s.path("value").isMissingNode()) map.put(stage, s.path("value").asDouble());
        }
        return map;
    }

    // ── summary ───────────────────────────────────────────────────────────

    private String buildSummary(List<RuleDelta> rules, int scoreDelta, boolean isFirst) {
        if (isFirst) return "First reel — baseline established. Fix the red items below and post the next reel.";
        long fixed = rules.stream().filter(r -> "fixed".equals(r.status())).count();
        long broken = rules.stream().filter(r -> "still_broken".equals(r.status())).count();
        long newV   = rules.stream().filter(r -> "new".equals(r.status())).count();
        String scoreStr = scoreDelta > 0 ? "+" + scoreDelta : String.valueOf(scoreDelta);
        if (fixed == 0 && broken == 0 && newV == 0) return "No previous findings to compare. Run analysis on the previous reel first.";
        return String.format("Score %s pts. %s rule%s fixed, %s still broken%s.",
                scoreStr, fixed, fixed == 1 ? "" : "s", broken,
                newV > 0 ? ", " + newV + " new" : "");
    }
}
