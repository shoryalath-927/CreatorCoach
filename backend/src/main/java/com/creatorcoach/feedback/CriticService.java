package com.creatorcoach.feedback;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.domain.CriticPrediction;
import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.CriticPredictionRepository;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.creatorcoach.feedback.repo.GeneStatRepository;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * D1 critic: evaluates a storyboard genome before the creator posts.
 *
 * Stage 1: returns rule violations only (no score prediction).
 * Stage 2+: also predicts skip / completion / save_rate / share_rate / score using
 *            v1 rule-based priors (falls back to hardcoded constants in cold start).
 */
@Service
public class CriticService {

    public record Violation(String rule, String statement, String fix) {}

    public record CritiqueResult(
            boolean ok,
            List<Violation> violations,   // hard rule failures — block posting
            List<Violation> warnings,     // soft rule failures — advisory
            Predicted predicted,
            ReelGenome suggestedGenome    // genome after applying suggested fixes
    ) {}

    public record Predicted(Double skip, Double completion, Double saveRate, Double shareRate, Double score) {}

    private final RulebookEngine engine;
    private final GenomeDeriver deriver;
    private final FeedbackRuleRepository rules;
    private final GeneStatRepository geneStats;
    private final CriticPredictionRepository predictions;
    private final ReelGenomeRepository genomes;
    private final ObjectMapper json;
    private final int feedbackStage;

    public CriticService(RulebookEngine engine, GenomeDeriver deriver, FeedbackRuleRepository rules,
                         GeneStatRepository geneStats, CriticPredictionRepository predictions,
                         ReelGenomeRepository genomes, ObjectMapper json, AppProperties props) {
        this.engine = engine;
        this.deriver = deriver;
        this.rules = rules;
        this.geneStats = geneStats;
        this.predictions = predictions;
        this.genomes = genomes;
        this.json = json;
        this.feedbackStage = props.feedback() != null ? props.feedback().stage() : 1;
    }

    @Transactional
    public CritiqueResult critique(ReelGenome genome, JsonNode storyboard, List<JsonNode> voiceLines) {
        // Merge storyboard-derived genes into the genome (non-destructive)
        deriver.derive(genome, storyboard, voiceLines, null);

        // Run rulebook — no account context needed for the critic
        List<RulebookEngine.Finding> findings = engine.evaluate(genome, null, null);

        List<Violation> hard = findings.stream()
                .filter(f -> "high".equals(f.severity()))
                .map(f -> new Violation(f.ruleId(), f.statement(), f.fix()))
                .toList();
        List<Violation> soft = findings.stream()
                .filter(f -> "medium".equals(f.severity()))
                .map(f -> new Violation(f.ruleId(), f.statement(), f.fix()))
                .toList();

        boolean ok = hard.isEmpty();

        Predicted pred = feedbackStage >= 2 ? predict(genome) : null;

        // Build suggested genome: apply the first fix for each hard violation
        ReelGenome suggested = applyFixes(genome, hard);

        return new CritiqueResult(ok, hard, soft, pred, suggested);
    }

    /** Store critic predictions when the reel is marked as posted. */
    @Transactional
    public void storePredictions(IgReel reel, Predicted pred) {
        if (pred == null) return;
        store(reel, "skip", pred.skip());
        store(reel, "completion", pred.completion());
        store(reel, "save_rate", pred.saveRate());
        store(reel, "share_rate", pred.shareRate());
        store(reel, "score", pred.score());
    }

    // ── v1 predictor ──────────────────────────────────────────────────────

    Predicted predict(ReelGenome g) {
        double skip = predictSkip(g);
        double completion = predictCompletion(g);
        double saveRate = predictSaveRate(g);
        double shareRate = predictShareRate(g);

        // Score: hook 25 + hold 30 + value 35, normalised to 90
        double hook = Math.max(0, 25 * (1 - Math.max(0, (skip - 25) / 40.0)));
        double hold = Math.max(0, 30 * Math.min(1, (completion - 0.15) / 0.45));
        double value = saveRate >= 0.03 ? 30 : saveRate >= 0.015 ? 20 : saveRate >= 0.005 ? 10 : 3;
        double score = Math.min(100, (hook + hold + value) * 100.0 / 90.0);

        return new Predicted(skip, completion, saveRate, shareRate, score);
    }

    private double predictSkip(ReelGenome g) {
        // Base from hook type
        double base = switch (orElse(g.getHookType(), "")) {
            case "conflict_first"  -> 38.0;
            case "result_first"    -> 40.0;
            case "bold_claim"      -> 42.0;
            case "myth_bust"       -> 44.0;
            case "question_setup"  -> 55.0;
            default                -> 50.0;
        };
        // First frame empty → worse
        if ("empty".equals(g.getFirstFrameDensity())) base += 10;
        else if ("text+visual".equals(g.getFirstFrameDensity())) base -= 8;
        // GeneStat adjustment if available
        base = geneStatAdjust(base, "hook_type", g.getHookType(), "skip");
        return clamp(base, 10, 90);
    }

    private double predictCompletion(ReelGenome g) {
        double base = switch (orElse(g.getLengthBucket(), "")) {
            case "<=20s"  -> 0.55;
            case "21-35s" -> 0.45;
            case "36-50s" -> 0.38;
            case "51-75s" -> 0.28;
            case ">75s"   -> 0.20;
            default       -> 0.35;
        };
        // Early payoff → better completion
        if (g.getPayoffPosition() != null && g.getPayoffPosition() <= 0.5) base += 0.08;
        else if (g.getPayoffPosition() != null && g.getPayoffPosition() > 0.7) base -= 0.08;
        return clamp(base, 0.05, 0.90);
    }

    private double predictSaveRate(ReelGenome g) {
        double base = Boolean.TRUE.equals(g.getHasAnswerCard()) ? 0.025 : 0.010;
        if (Boolean.TRUE.equals(g.getHasConcreteVisual())) base += 0.005;
        return clamp(base, 0.001, 0.10);
    }

    private double predictShareRate(ReelGenome g) {
        return switch (orElse(g.getShareTrigger(), "none")) {
            case "send_to_someone" -> 0.012;
            case "tag_a_friend"    -> 0.009;
            default                -> 0.004;
        };
    }

    private double geneStatAdjust(double base, String gene, String option, String metric) {
        if (option == null) return base;
        return geneStats.findByGeneAndOptionValue(gene, option)
                .filter(gs -> gs.getN() >= 3)
                .map(gs -> base + gs.getMeanDelta() * 0.3) // partial adjustment
                .orElse(base);
    }

    // ── genome fix applicator ─────────────────────────────────────────────

    private ReelGenome applyFixes(ReelGenome genome, List<Violation> violations) {
        if (violations.isEmpty()) return genome;
        // Build a copy (shallow) with fixes applied
        ReelGenome copy = new ReelGenome();
        copy.setHookType(genome.getHookType());
        copy.setFirstFrameDensity(genome.getFirstFrameDensity());
        copy.setLengthSec(genome.getLengthSec());
        copy.setLengthBucket(genome.getLengthBucket());
        copy.setSetupShare(genome.getSetupShare());
        copy.setPayoffPosition(genome.getPayoffPosition());
        copy.setPayoffSec(genome.getPayoffSec());
        copy.setConceptsPerReel(genome.getConceptsPerReel());
        copy.setAnalogy(genome.getAnalogy());
        copy.setShareTrigger(genome.getShareTrigger());
        copy.setVoicePaceWps(genome.getVoicePaceWps());
        copy.setMaxHoldSec(genome.getMaxHoldSec());
        copy.setCoverFrame(genome.getCoverFrame());
        copy.setTopic(genome.getTopic());
        copy.setHasConcreteVisual(genome.getHasConcreteVisual());
        copy.setHasAnswerCard(genome.getHasAnswerCard());

        for (Violation v : violations) {
            rules.findById(v.rule()).ifPresent(rule -> applyFix(copy, rule));
        }
        return copy;
    }

    private void applyFix(ReelGenome g, FeedbackRule rule) {
        if (rule.getFixJson() == null) return;
        try {
            JsonNode fix = json.readTree(rule.getFixJson());
            String gene = fix.path("gene").asText(null);
            String set  = fix.path("set").asText(null);
            if (gene == null || set == null) return;
            switch (gene) {
                case "first_frame_density" -> g.setFirstFrameDensity(set);
                case "hook_type"           -> g.setHookType(set);
                case "cover_frame"         -> g.setCoverFrame(set);
                case "share_trigger"       -> g.setShareTrigger(set);
                case "concepts_per_reel"   -> g.setConceptsPerReel(parseIntSafe(set));
            }
        } catch (Exception ignored) {}
    }

    private void store(IgReel reel, String stage, Double value) {
        if (value == null) return;
        CriticPrediction p = new CriticPrediction();
        p.setReel(reel);
        p.setStage(stage);
        p.setPredicted(value);
        p.setModelVersion("v1-rule-based");
        predictions.save(p);
    }

    private static String orElse(String v, String def) { return v != null ? v : def; }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
    private static Integer parseIntSafe(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9]","").substring(0,1)); } catch (Exception e) { return null; } }
}
