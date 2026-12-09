package com.creatorcoach.feedback;

import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.domain.CriticPrediction;
import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Builds the card JSON deterministically from computed inputs.
 * The LLM only fills the verdict headline (Stage 2+); Stage 1 uses a template headline.
 * Every number in the JSON comes from the inputs — no inference.
 */
@Component
public class CardBuilder {

    // Cold-start reference ranges (< 3 reels in account history)
    private static final double REF_SKIP_RATE    = 40.0;  // %
    private static final double REF_COMPLETION   = 0.35;  // fraction
    private static final double REF_SAVE_RATE    = 0.015; // fraction per reach
    private static final double REF_SHARE_RATE   = 0.005;

    private final FeedbackRuleRepository rules;
    private final ObjectMapper json;

    public CardBuilder(FeedbackRuleRepository rules, ObjectMapper json) {
        this.rules = rules;
        this.json = json;
    }

    public ObjectNode build(IgReel reel, ReelGenome genome, FunnelMetrics metrics,
                            List<RulebookEngine.Finding> findings, int hours,
                            Long refViews, List<CriticPrediction> storedPredictions) {
        ObjectNode root = json.createObjectNode();
        root.put("reel_id", reel.getMediaId());
        root.put("analysed_at_hours", hours);
        // Section 4: actual snapshot age used ("based on numbers at Xh")
        root.put("based_on_hours_actual", metrics != null ? metrics.ageHours() : (double) hours);

        root.set("verdict", verdict(metrics, findings));
        root.set("funnel", funnel(metrics, refViews));
        root.set("dropoff", dropoff(reel, genome, metrics));
        root.set("fixes", fixes(findings));
        root.set("keep", keep());
        root.set("critic_vs_reality", criticVsReality(metrics, storedPredictions));
        root.putNull("next_brief"); // populated by generator in Stage 2+

        return root;
    }

    // ── verdict ──────────────────────────────────────────────────────────────

    private ObjectNode verdict(FunnelMetrics m, List<RulebookEngine.Finding> findings) {
        ObjectNode v = json.createObjectNode();

        int hookScore  = scoreHook(m);
        int holdScore  = scoreHold(m);
        int valueScore = scoreValue(m);

        // Renormalise if conversion is missing (always null in Stage 1)
        double totalWeight = 25 + 30 + 35; // 90
        int score = (int) Math.round((hookScore + holdScore + valueScore) * 100.0 / totalWeight);
        score = Math.max(0, Math.min(100, score));

        v.put("headline", headline(score, findings));
        v.put("score", score);
        ObjectNode parts = v.putObject("parts");
        parts.put("hook", hookScore);
        parts.put("hold", holdScore);
        parts.put("value", valueScore);
        parts.putNull("conversion");
        v.put("benchmark_tier", m.benchmarkTier());
        return v;
    }

    private int scoreHook(FunnelMetrics m) {
        if (m.skipRate() == null) return 12; // neutral
        double skip = m.skipRate();
        if (skip <= 25) return 25;
        if (skip >= 65) return 0;
        return (int) Math.round(25.0 * (65 - skip) / 40.0);
    }

    private int scoreHold(FunnelMetrics m) {
        if (m.completion() == null) return 15;
        double c = m.completion();
        if (c >= 0.60) return 30;
        if (c <= 0.15) return 0;
        return (int) Math.round(30.0 * (c - 0.15) / 0.45);
    }

    private int scoreValue(FunnelMetrics m) {
        int s = 0;
        if (m.saveRate() != null) {
            double sr = m.saveRate();
            if (sr >= 0.03) s += 30;
            else if (sr >= 0.015) s += 20;
            else if (sr >= 0.005) s += 10;
            else s += 3;
        } else {
            s += 15;
        }
        if (m.shareRate() != null) {
            double shr = m.shareRate();
            if (shr >= 0.01) s = Math.min(35, s + 5);
            else if (shr >= REF_SHARE_RATE) s = Math.min(35, s + 2);
        }
        return Math.min(35, s);
    }

    private String headline(int score, List<RulebookEngine.Finding> findings) {
        boolean hookBad = findings.stream().anyMatch(f -> f.ruleId().equals("R-001") || f.ruleId().equals("R-002"));
        boolean holdBad = findings.stream().anyMatch(f -> f.ruleId().equals("R-003") || f.ruleId().equals("R-005"));
        if (score >= 65) return hookBad ? "Strong content, weak opening" : "Above average across the board";
        if (score >= 40) return hookBad ? "Good content, hook needs work" : holdBad ? "Hook held attention, hold dropped early" : "Solid start, room to grow";
        return hookBad ? "Hook lost most viewers in 3 s — fix that first" : "Below your usual — review the fixes below";
    }

    // ── funnel ───────────────────────────────────────────────────────────────

    private ArrayNode funnel(FunnelMetrics m, Long refViews) {
        ArrayNode arr = json.createArrayNode();

        addFunnelStage(arr, "views", toD(m.views()),
                toD(refViews), false, "Views");
        addFunnelStage(arr, "passed_3s", m.passedThreeSec(),
                1.0 - REF_SKIP_RATE / 100.0, false, "Passed 3 s");
        addFunnelStage(arr, "avg_watch_sec", m.avgWatchSec(),
                null, false, "Avg watch");
        addFunnelStage(arr, "completion", m.completion(),
                REF_COMPLETION, false, "Completion");
        addFunnelStage(arr, "save_rate", m.saveRate(),
                REF_SAVE_RATE, false, "Save rate");
        addFunnelStage(arr, "share_rate", m.shareRate(),
                REF_SHARE_RATE, false, "Share rate");
        return arr;
    }

    private void addFunnelStage(ArrayNode arr, String stage, Double value, Double ref,
                                 boolean lowerBetter, String label) {
        if (value == null) return;
        ObjectNode n = arr.addObject();
        n.put("stage", stage);
        n.put("value", round4(value));
        if (ref != null) n.put("ref", round4(ref));
        n.put("status", FunnelMetrics.status(value, ref, lowerBetter));
        n.put("label", label);
    }

    // ── dropoff ──────────────────────────────────────────────────────────────

    private ObjectNode dropoff(IgReel reel, ReelGenome genome, FunnelMetrics m) {
        ObjectNode d = json.createObjectNode();
        Double length = genome != null && genome.getLengthSec() != null
                ? genome.getLengthSec()
                : reel.getDurationSec() != null ? reel.getDurationSec().doubleValue() : null;
        if (length != null) d.put("length_sec", length);

        ArrayNode markers = d.putArray("markers");
        // T+3: skip rate marker
        if (m.skipRate() != null) {
            ObjectNode mk = markers.addObject();
            mk.put("t", 3);
            mk.put("label", String.format(Locale.ROOT, "%.0f%% gone", m.skipRate()));
        }
        // T+avgWatch: average viewer drop-off
        if (m.avgWatchSec() != null) {
            ObjectNode mk = markers.addObject();
            mk.put("t", round2(m.avgWatchSec()));
            mk.put("label", "average viewer");
            if (genome != null) tagScene(mk, genome, m.avgWatchSec());
        }
        // T+stayerWatch: hook survivors estimate
        if (m.stayerWatchSec() != null) {
            ObjectNode mk = markers.addObject();
            mk.put("t", round2(m.stayerWatchSec()));
            mk.put("label", "hook survivors (est.)");
            if (genome != null) tagScene(mk, genome, m.stayerWatchSec());
        }

        ArrayNode payoffs = d.putArray("payoffs");
        if (genome != null && genome.getPayoffSec() != null) {
            ObjectNode p = payoffs.addObject();
            p.put("t", round2(genome.getPayoffSec()));
            p.put("label", "most saveable");
        }
        return d;
    }

    private void tagScene(ObjectNode mk, ReelGenome g, double t) {
        // Best-effort: label scene based on rough position relative to payoff
        if (g.getPayoffSec() != null && t < g.getPayoffSec()) mk.put("scene", "build");
        else if (g.getPayoffSec() != null) mk.put("scene", "value");
    }

    // ── fixes ─────────────────────────────────────────────────────────────────

    private ArrayNode fixes(List<RulebookEngine.Finding> findings) {
        ArrayNode arr = json.createArrayNode();
        // High severity first, then medium; max 5
        findings.stream()
                .sorted((a, b) -> a.severity().equals("high") && !b.severity().equals("high") ? -1 : 0)
                .limit(5)
                .forEach(f -> {
                    ObjectNode n = arr.addObject();
                    n.put("rule", f.ruleId());
                    n.put("severity", f.severity());
                    ArrayNode ev = n.putArray("evidence");
                    f.evidence().forEach(ev::add);
                    n.put("fix", shortFix(f));
                    n.putNull("example"); // LLM fills this in Stage 2+
                });
        return arr;
    }

    private String shortFix(RulebookEngine.Finding f) {
        // Derive a short imperative fix from the statement
        String s = f.statement();
        if (s == null || s.isBlank()) return "See rule " + f.ruleId();
        // Trim trailing period and return first sentence
        int dot = s.indexOf('.');
        return dot > 0 ? s.substring(0, dot) : (s.length() > 120 ? s.substring(0, 120) + "…" : s);
    }

    // ── keep ─────────────────────────────────────────────────────────────────

    private ArrayNode keep() {
        ArrayNode arr = json.createArrayNode();
        rules.findByRuleTypeAndStatus("keep", "hypothesis").forEach(r -> arr.add(r.getId() + ": " + shortStatement(r)));
        rules.findByRuleTypeAndStatus("keep", "confirmed").forEach(r -> arr.add(r.getId() + ": " + shortStatement(r)));
        return arr;
    }

    private String shortStatement(FeedbackRule r) {
        String s = r.getStatement();
        if (s == null) return r.getId();
        int dot = s.indexOf('.');
        return dot > 0 ? s.substring(0, dot) : (s.length() > 60 ? s.substring(0, 60) + "…" : s);
    }

    // ── critic vs reality ────────────────────────────────────────────────────

    private ArrayNode criticVsReality(FunnelMetrics m, List<CriticPrediction> stored) {
        ArrayNode arr = json.createArrayNode();
        // Map stored predictions by stage name
        java.util.Map<String, Double> predMap = new java.util.HashMap<>();
        if (stored != null) stored.forEach(p -> predMap.put(p.getStage(), p.getPredicted()));

        addCvR(arr, "skip",       m.skipRate() == null ? null : m.skipRate() / 100.0, predMap.get("skip"));
        addCvR(arr, "completion", m.completion(),                                       predMap.get("completion"));
        addCvR(arr, "save_rate",  m.saveRate(),                                          predMap.get("save_rate"));
        addCvR(arr, "share_rate", m.shareRate(),                                         predMap.get("share_rate"));
        return arr;
    }

    private void addCvR(ArrayNode arr, String stage, Double real, Double predicted) {
        if (real == null) return;
        ObjectNode n = arr.addObject();
        n.put("stage", stage);
        if (predicted != null) n.put("predicted", round4(predicted));
        else n.putNull("predicted");
        n.put("real", round4(real));
        if (predicted == null) n.put("note", "critic not calibrated yet");
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static Double toD(Long l) { return l == null ? null : l.doubleValue(); }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round4(double v) { return Math.round(v * 10000.0) / 10000.0; }
}
