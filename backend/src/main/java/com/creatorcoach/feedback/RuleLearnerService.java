package com.creatorcoach.feedback;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.domain.RuleChange;
import com.creatorcoach.feedback.domain.RuleState;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.creatorcoach.feedback.repo.RuleChangeRepository;
import com.creatorcoach.feedback.repo.RuleStateRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Evidence-based rulebook learner.
 *
 * Run after every 24-hour snapshot is recorded. For each rule whose gene is
 * present in the reel's genome:
 *   1. Classify the reel as compliant / non-compliant.
 *   2. Classify the reel as good / not-good on the rule's target metric vs
 *      the account median over previous reels.
 *   3. Update the Beta posteriors for the per-account RuleState.
 *   4. Recompute confidence via 2 000 Monte Carlo samples.
 *   5. Map confidence → new status (at most one level per reel).
 *   6. If status changed, write a RuleChange with a plain-English reason.
 *
 * Stage 1: status changes are proposals (approvedBy = null).  They must be
 * approved by the user before the engine uses them.  Stage 2+: auto-applied.
 */
@Service
public class RuleLearnerService {

    private static final Logger log = LoggerFactory.getLogger(RuleLearnerService.class);

    // Status ordering for one-level-per-reel constraint (index = strength)
    private static final List<String> STATUS_ORDER =
            List.of("RETIRED", "CONTESTED", "HYPOTHESIS", "SUGGEST", "BLOCK");

    private static final int MONTE_CARLO_SAMPLES = 2_000;
    private static final long MONTE_CARLO_SEED   = 42L;

    // Cold-start reference values used when fewer than 2 previous reels exist
    private static final Map<String, Double> COLD_START = Map.of(
            "skip_rate",  40.0,
            "completion", 0.35,
            "save_rate",  0.015,
            "share_rate", 0.005,
            "views_24h",  500.0
    );

    private final FeedbackRuleRepository    feedbackRules;
    private final RuleStateRepository       ruleStates;
    private final RuleChangeRepository      ruleChanges;
    private final IgReelRepository          reelRepo;
    private final IgReelSnapshotRepository  snapRepo;
    private final ObjectMapper              mapper;

    public RuleLearnerService(FeedbackRuleRepository feedbackRules,
                              RuleStateRepository ruleStates,
                              RuleChangeRepository ruleChanges,
                              IgReelRepository reelRepo,
                              IgReelSnapshotRepository snapRepo,
                              ObjectMapper mapper) {
        this.feedbackRules = feedbackRules;
        this.ruleStates    = ruleStates;
        this.ruleChanges   = ruleChanges;
        this.reelRepo      = reelRepo;
        this.snapRepo      = snapRepo;
        this.mapper        = mapper;
    }

    @Transactional
    public void learn(IgReel reel, ReelGenome genome, FunnelMetrics metrics) {
        if (genome == null) return;

        Long accountId = reel.getAccount().getId();
        Map<String, Double> medians = computeMedians(accountId, reel.getId());

        for (FeedbackRule rule : feedbackRules.findAll()) {
            if (rule.getGene() == null || rule.getCompliantValues() == null) continue;

            Boolean complied = isCompliant(rule, genome);
            if (complied == null) continue; // UNKNOWN gene value — skip

            Boolean good = isGood(rule.getTargetMetric(), metrics, medians);
            if (good == null) continue; // no metric data

            RuleState state  = getOrCreate(rule, reel.getAccount());
            String oldStatus = state.getStatus();
            double oldConf   = state.getConfidence();

            // Update posteriors
            if (complied) {
                state.setNCompliant(state.getNCompliant() + 1);
                if (good) state.setAlpha(state.getAlpha() + 1);
                else      state.setBeta(state.getBeta() + 1);
            } else {
                state.setNNonCompliant(state.getNNonCompliant() + 1);
                if (good) state.setAlphaN(state.getAlphaN() + 1);
                else      state.setBetaN(state.getBetaN() + 1);
            }

            double confidence = monteCarloConfidence(state);
            state.setConfidence(confidence);

            String rawStatus  = computeStatus(state, rule.isHard());
            String newStatus  = clampOneLevel(oldStatus, rawStatus);
            state.setStatus(newStatus);
            state.setVersion(state.getVersion() + 1);
            state.setUpdatedAt(Instant.now());
            ruleStates.save(state);

            if (!newStatus.equals(oldStatus)) {
                RuleChange change = new RuleChange();
                change.setAccount(reel.getAccount());
                change.setRule(rule);
                change.setFromStatus(oldStatus);
                change.setToStatus(newStatus);
                change.setFromConfidence(oldConf);
                change.setToConfidence(confidence);
                change.setReason(buildReason(rule, state, oldStatus, newStatus));
                change.setReel(reel);
                change.setCreatedAt(Instant.now());
                // approvedBy = null → pending (Stage 1 only applies after user approves)
                ruleChanges.save(change);
                log.info("RuleChange: {} {}→{} conf={:.2f} (reel {})",
                        rule.getId(), oldStatus, newStatus, confidence, reel.getId());
            }
        }
    }

    // ── compliance ─────────────────────────────────────────────────────────

    Boolean isCompliant(FeedbackRule rule, ReelGenome genome) {
        try {
            List<String> values = mapper.readValue(rule.getCompliantValues(),
                    new TypeReference<List<String>>() {});
            String val = geneValue(rule.getGene(), genome);
            if (val == null) return null;
            return values.contains(val);
        } catch (Exception e) {
            return null;
        }
    }

    String geneValue(String gene, ReelGenome g) {
        return switch (gene) {
            case "hook_type"           -> g.getHookType();
            case "first_frame_density" -> g.getFirstFrameDensity();
            case "duration_bucket"     -> g.getLengthBucket();
            case "cover_frame"         -> g.getCoverFrame();
            case "share_trigger"       -> g.getShareTrigger();
            case "concepts_per_reel"   -> g.getConceptsPerReel() == null ? null
                                              : String.valueOf(g.getConceptsPerReel());
            case "voice_pace_wps"      -> g.getVoicePaceWps() == null ? null
                                              : voicePaceBucket(g.getVoicePaceWps());
            case "payoff_position"     -> g.getPayoffPosition() == null ? null
                                              : payoffBucket(g.getPayoffPosition());
            case "setup_share"         -> g.getSetupShare() == null ? null
                                              : (g.getSetupShare() <= 0.15 ? "<=0.15" : ">0.15");
            case "concrete_visual"     -> g.getHasConcreteVisual() == null ? null
                                              : String.valueOf(g.getHasConcreteVisual());
            default                    -> null;
        };
    }

    private String voicePaceBucket(double wps) {
        if (wps < 2.5)  return "<2.5";
        if (wps < 3.0)  return "2.5-3";
        if (wps <= 3.5) return "3-3.5";
        return ">3.5";
    }

    private String payoffBucket(double pos) {
        if (pos <= 0.3) return "<=0.3";
        if (pos <= 0.4) return "<=0.4";
        if (pos <= 0.5) return "<=0.5";
        return "<=0.6";
    }

    // ── metric comparison ──────────────────────────────────────────────────

    Boolean isGood(String targetMetric, FunnelMetrics metrics, Map<String, Double> medians) {
        if (targetMetric == null) return null;
        return switch (targetMetric) {
            case "PASS_3S"         -> metrics.skipRate()  == null ? null
                                          : metrics.skipRate() < medians.getOrDefault("skip_rate", COLD_START.get("skip_rate"));
            case "AVG_WATCH_RATIO" -> metrics.completion() == null ? null
                                          : metrics.completion() > medians.getOrDefault("completion", COLD_START.get("completion"));
            case "SAVE_RATE"       -> metrics.saveRate()  == null ? null
                                          : metrics.saveRate() > medians.getOrDefault("save_rate", COLD_START.get("save_rate"));
            case "SHARE_RATE"      -> metrics.shareRate() == null ? null
                                          : metrics.shareRate() > medians.getOrDefault("share_rate", COLD_START.get("share_rate"));
            case "VIEWS_24H"       -> metrics.views()     == null ? null
                                          : metrics.views() > medians.getOrDefault("views_24h", COLD_START.get("views_24h"));
            default                -> null;
        };
    }

    // ── status mapping ─────────────────────────────────────────────────────

    String computeStatus(RuleState state, boolean hard) {
        if (hard) return "BLOCK";
        int n = state.getNCompliant() + state.getNNonCompliant();
        double c = state.getConfidence();
        if (c > 0.85 && n >= 5) return "BLOCK";
        if (c >= 0.65)          return "SUGGEST";
        if (c >= 0.4)           return "HYPOTHESIS";
        if (c < 0.4  && n >= 2) return "CONTESTED";
        if (c < 0.25 && n >= 6) return "RETIRED";
        return "HYPOTHESIS";
    }

    /** Never move more than one level in STATUS_ORDER per reel. */
    String clampOneLevel(String from, String to) {
        int fi = STATUS_ORDER.indexOf(from);
        int ti = STATUS_ORDER.indexOf(to);
        if (fi < 0 || ti < 0) return to;
        if (ti > fi + 1) return STATUS_ORDER.get(fi + 1);
        if (ti < fi - 1) return STATUS_ORDER.get(fi - 1);
        return to;
    }

    // ── Monte Carlo confidence ──────────────────────────────────────────────

    double monteCarloConfidence(RuleState s) {
        Random rng = new Random(MONTE_CARLO_SEED);
        int wins = 0;
        for (int i = 0; i < MONTE_CARLO_SAMPLES; i++) {
            double compliant    = sampleBeta(s.getAlpha(),  s.getBeta(),  rng);
            double nonCompliant = sampleBeta(s.getAlphaN(), s.getBetaN(), rng);
            if (compliant > nonCompliant) wins++;
        }
        return (double) wins / MONTE_CARLO_SAMPLES;
    }

    private double sampleBeta(double alpha, double beta, Random rng) {
        double x = sampleGamma(alpha, rng);
        double y = sampleGamma(beta,  rng);
        return x / (x + y + 1e-10);
    }

    /** Marsaglia–Tsang fast gamma sampler. */
    private double sampleGamma(double shape, Random rng) {
        if (shape < 1.0) {
            return sampleGamma(shape + 1.0, rng) * Math.pow(rng.nextDouble(), 1.0 / shape);
        }
        double d = shape - 1.0 / 3.0;
        double c = 1.0 / Math.sqrt(9.0 * d);
        while (true) {
            double x, v;
            do { x = rng.nextGaussian(); v = 1.0 + c * x; } while (v <= 0);
            v = v * v * v;
            double u  = rng.nextDouble();
            double x2 = x * x;
            if (u < 1.0 - 0.331 * x2 * x2) return d * v;
            if (Math.log(u) < 0.5 * x2 + d * (1.0 - v + Math.log(v))) return d * v;
        }
    }

    // ── helpers ────────────────────────────────────────────────────────────

    private RuleState getOrCreate(FeedbackRule rule, IgAccount account) {
        return ruleStates.findByRuleIdAndAccountId(rule.getId(), account.getId())
                .orElseGet(() -> {
                    double a = rule.getPriorMean() * rule.getPriorStrength();
                    double b = (1.0 - rule.getPriorMean()) * rule.getPriorStrength();
                    RuleState s = new RuleState();
                    s.setRule(rule);
                    s.setAccount(account);
                    s.setAlpha(Math.max(0.1, a));
                    s.setBeta(Math.max(0.1, b));
                    s.setAlphaN(1.0);
                    s.setBetaN(1.0);
                    s.setUpdatedAt(Instant.now());
                    return s;
                });
    }

    /** Compute per-metric medians over previous reels' 24-hour snapshots. */
    private Map<String, Double> computeMedians(Long accountId, Long excludeReelId) {
        List<IgReel> prevReels = reelRepo.findByAccountIdAndIdNotOrderByPostedAtDesc(
                accountId, excludeReelId, PageRequest.of(0, 20));
        if (prevReels.size() < 2) return new HashMap<>(COLD_START);

        List<Double> skips = new ArrayList<>(), completions = new ArrayList<>(),
                saves = new ArrayList<>(), shares = new ArrayList<>(), views = new ArrayList<>();

        for (IgReel r : prevReels) {
            snapRepo.findByReelIdOrderByTakenAtAsc(r.getId()).stream()
                    .filter(s -> s.getHoursSincePost() >= 20 && s.getHoursSincePost() <= 30)
                    .findFirst()
                    .ifPresent(s -> {
                        if (s.getSkipRate()  != null) skips.add(s.getSkipRate());
                        if (s.getViews()     != null) views.add((double) s.getViews());
                        // derive save/share rate from snapshot fields if available
                        Double reach = deriveReach(s);
                        if (reach != null && reach > 0) {
                            if (s.getSaved()   != null) saves.add(s.getSaved()   / reach);
                            if (s.getShares()  != null) shares.add(s.getShares() / reach);
                        }
                        // completion from avgWatchTime and reel duration
                        if (s.getAvgWatchTimeMs() != null && r.getDurationSec() != null
                                && r.getDurationSec() > 0) {
                            completions.add(s.getAvgWatchTimeMs() / 1000.0 / r.getDurationSec());
                        }
                    });
        }

        Map<String, Double> m = new HashMap<>(COLD_START);
        median(skips).ifPresent(v  -> m.put("skip_rate",  v));
        median(completions).ifPresent(v -> m.put("completion", v));
        median(saves).ifPresent(v  -> m.put("save_rate",  v));
        median(shares).ifPresent(v -> m.put("share_rate", v));
        median(views).ifPresent(v  -> m.put("views_24h",  v));
        return m;
    }

    private Double deriveReach(IgReelSnapshot s) {
        // Instagram doesn't expose reach directly in Basic Display — use views as proxy
        return s.getViews() == null ? null : (double) s.getViews();
    }

    private Optional<Double> median(List<Double> vals) {
        if (vals.isEmpty()) return Optional.empty();
        List<Double> sorted = new ArrayList<>(vals);
        Collections.sort(sorted);
        int mid = sorted.size() / 2;
        double m = sorted.size() % 2 == 1 ? sorted.get(mid)
                : (sorted.get(mid - 1) + sorted.get(mid)) / 2.0;
        return Optional.of(m);
    }

    private String buildReason(FeedbackRule rule, RuleState state, String from, String to) {
        String dir = STATUS_ORDER.indexOf(to) > STATUS_ORDER.indexOf(from) ? "strengthened" : "weakened";
        return String.format("%s %s: %.0f%% confidence, %d compliant + %d non-compliant reels",
                rule.getId(), dir, state.getConfidence() * 100,
                state.getNCompliant(), state.getNNonCompliant());
    }
}
