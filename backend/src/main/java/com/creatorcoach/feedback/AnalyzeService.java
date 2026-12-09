package com.creatorcoach.feedback;

import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.feedback.domain.AnalysisReport;
import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.domain.RuleEvidence;
import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.feedback.repo.CriticPredictionRepository;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.feedback.repo.RuleEvidenceRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.creatorcoach.service.BenchmarkService;
import com.creatorcoach.service.NotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Runs the feedback-loop analysis at a given checkpoint (24 / 72 / 168 hours).
 *
 * Steps (matching the spec):
 *  1. Find the nearest snapshot.
 *  2. Compute FunnelMetrics + benchmark tier.
 *  3. Run the rulebook engine.
 *  4. Build the card JSON.
 *  5. Record rule evidence and update confidence.
 *  6. Persist the AnalysisReport.
 */
@Service
public class AnalyzeService {

    private static final Logger log = LoggerFactory.getLogger(AnalyzeService.class);

    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final ReelGenomeRepository genomes;
    private final FeedbackRuleRepository rules;
    private final RuleEvidenceRepository evidence;
    private final AnalysisReportRepository reports;
    private final BenchmarkService benchmarks;
    private final RulebookEngine engine;
    private final CardBuilder cards;
    private final RuleLearnerService learner;
    private final CriticPredictionRepository predictions;
    private final ObjectMapper json;

    public AnalyzeService(IgReelRepository reels, IgReelSnapshotRepository snapshots,
                          ReelGenomeRepository genomes, FeedbackRuleRepository rules,
                          RuleEvidenceRepository evidence, AnalysisReportRepository reports,
                          BenchmarkService benchmarks, RulebookEngine engine,
                          CardBuilder cards, RuleLearnerService learner,
                          CriticPredictionRepository predictions, ObjectMapper json) {
        this.reels = reels;
        this.snapshots = snapshots;
        this.genomes = genomes;
        this.rules = rules;
        this.evidence = evidence;
        this.reports = reports;
        this.benchmarks = benchmarks;
        this.engine = engine;
        this.cards = cards;
        this.learner = learner;
        this.predictions = predictions;
        this.json = json;
    }

    /**
     * Analyses the reel at the given checkpoint. Idempotent: if a report for this
     * reel+hours already exists it is returned unchanged.
     *
     * @param reelId  internal reel id
     * @param hours   24 | 72 | 168
     * @return the saved (or existing) AnalysisReport
     */
    @Transactional
    public AnalysisReport analyze(Long reelId, int hours) {
        return analyze(reelId, hours, false);
    }

    @Transactional
    public AnalysisReport analyze(Long reelId, int hours, boolean force) {
        // Idempotency guard
        Optional<AnalysisReport> existing = reports.findByReelIdAndHours(reelId, hours);
        if (existing.isPresent()) {
            if (!force) return existing.get();
            reports.delete(existing.get());
            reports.flush();
        }

        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));

        // 1. Find nearest snapshot (within hours + 6h tolerance; force=true uses latest available)
        List<IgReelSnapshot> allSnaps = snapshots.findByReelIdOrderByTakenAtAsc(reelId);
        IgReelSnapshot snap = force
                ? allSnaps.stream().max(Comparator.comparingDouble(IgReelSnapshot::getHoursSincePost))
                        .orElseThrow(() -> new IllegalStateException("No snapshots for reel " + reelId))
                : nearestSnapshot(allSnaps, hours)
                        .orElseThrow(() -> new IllegalStateException(
                                "No snapshot within " + (hours + 6) + " h for reel " + reelId));

        // 2. Funnel metrics + benchmark tier
        String tier = benchmarkTier(reel);
        Double vel = viewsPerHour(allSnaps);
        FunnelMetrics metrics = FunnelMetrics.of(snap, reel, snap.getHoursSincePost(), tier, vel);

        // 3. Genome (may be null in Stage 1 — genome is tagged from storyboard)
        ReelGenome genome = genomes.findByReelId(reelId).orElse(null);

        // 4. Rulebook findings
        List<RulebookEngine.Finding> findings = engine.evaluate(genome, metrics, reel.getAccount());

        // 5. Reference views for funnel column
        Long refViews = referenceViews(reel, snap.getHoursSincePost());

        // 6. Build card JSON (critic_vs_reality uses stored predictions)
        List<com.creatorcoach.feedback.domain.CriticPrediction> preds = predictions.findByReelId(reelId);
        ObjectNode card = cards.build(reel, genome, metrics, findings, hours, refViews, preds);

        // 7. Record rule evidence (skip if already recorded for this reel)
        recordEvidence(reel, genome, metrics, findings);

        // 8. Persist — record actual snapshot age for Section 4 "based on Xh" display
        AnalysisReport report = new AnalysisReport();
        report.setReel(reel);
        report.setHours(hours);
        report.setReportJson(card.toString());
        report.setCreatedAt(Instant.now());
        report.setBasedOnHoursActual(snap.getHoursSincePost());
        AnalysisReport saved = reports.save(report);
        log.info("Analysis report saved: reel={} hours={} score={}",
                reelId, hours, card.path("verdict").path("score").asInt(-1));

        // 9. Bayesian rule learning — update per-account posteriors
        learner.learn(reel, genome, metrics);

        return saved;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Optional<IgReelSnapshot> nearestSnapshot(List<IgReelSnapshot> snaps, int targetHours) {
        double tolerance = targetHours + 6.0;
        return snaps.stream()
                .filter(s -> s.getHoursSincePost() >= targetHours * 0.8)
                .filter(s -> s.getHoursSincePost() <= tolerance)
                .min(Comparator.comparingDouble(s -> Math.abs(s.getHoursSincePost() - targetHours)));
    }

    private String benchmarkTier(IgReel reel) {
        long count = reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                reel.getAccount().getId(), reel.getId(),
                org.springframework.data.domain.PageRequest.of(0, 20)).stream().count();
        if (count < 3) return "cold_start_reference";
        if (count < 10) return "own_median";
        return "rolling_20";
    }

    private Double viewsPerHour(List<IgReelSnapshot> snaps) {
        // Velocity in first 2 h: views at nearest-to-2h snapshot divided by hours
        return snaps.stream()
                .filter(s -> s.getHoursSincePost() <= 2.5 && s.getViews() != null)
                .max(Comparator.comparingDouble(IgReelSnapshot::getHoursSincePost))
                .map(s -> s.getHoursSincePost() > 0 ? s.getViews() / s.getHoursSincePost() : null)
                .orElse(null);
    }

    private Long referenceViews(IgReel reel, double ageHours) {
        return benchmarks.benchmark(reel.getId())
                .map(b -> b.peerMedian().views())
                .orElse(null);
    }

    private void recordEvidence(IgReel reel, ReelGenome genome,
                                FunnelMetrics metrics, List<RulebookEngine.Finding> findings) {
        if (genome == null) return; // can't evaluate rule satisfaction without genome

        for (FeedbackRule rule : rules.findAll()) {
            if ("process".equals(rule.getRuleType())) continue;
            if (evidence.existsByRuleIdAndReelId(rule.getId(), reel.getId())) continue;

            boolean fired = findings.stream().anyMatch(f -> f.ruleId().equals(rule.getId()));
            boolean obeyed = !fired;
            double benchmarkScore = metrics.saveRate() != null ? metrics.saveRate() : 0.0;
            double refScore = 0.015; // cold-start reference save rate
            int outcome = obeyed ? (benchmarkScore >= refScore ? 1 : -1) : 0;

            RuleEvidence ev = new RuleEvidence();
            ev.setRule(rule);
            ev.setReel(reel);
            ev.setFired(fired);
            ev.setObeyed(obeyed);
            ev.setOutcome(outcome);
            evidence.save(ev);

            // Update rule confidence
            if (obeyed) {
                if (outcome == 1) rule.setSupport(rule.getSupport() + 1);
                else rule.setAgainstCount(rule.getAgainstCount() + 1);
                double c = (double) rule.getSupport() / (rule.getSupport() + rule.getAgainstCount() + 2.0);
                rule.setConfidence(c);
                int tests = rule.getSupport() + rule.getAgainstCount();
                if (tests >= 4) {
                    if (c >= 0.7) rule.setStatus("confirmed");
                    else if (c <= 0.3) rule.setStatus("retired");
                }
                rules.save(rule);
            }
        }
    }
}
