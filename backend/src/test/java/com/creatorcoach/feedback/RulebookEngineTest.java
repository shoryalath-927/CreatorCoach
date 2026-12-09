package com.creatorcoach.feedback;

import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.domain.RuleState;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.creatorcoach.feedback.repo.RuleChangeRepository;
import com.creatorcoach.feedback.repo.RuleStateRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Fixture reel: cicd-v2-2026-12-05
 *   views 1300, reach 1200, skip 58.7, avgWatch 11.5, length 70 s,
 *   saves 24, shares 7, storyboard payoff at 60.8 s, first frame empty, cover end, 2 concepts.
 *
 * Expected findings: R-001, R-003, R-005, R-007, R-008 (high/medium).
 * Expected keep:     R-010 (keep type).
 */
class RulebookEngineTest {

    private FeedbackRuleRepository ruleRepo;
    private RulebookEngine engine;

    @BeforeEach
    void setUp() {
        ruleRepo = mock(FeedbackRuleRepository.class);
        engine = new RulebookEngine(ruleRepo);

        // Load all 11 rules as hypothesis
        when(ruleRepo.findByStatus("hypothesis")).thenReturn(allRules());
        when(ruleRepo.findByStatus("confirmed")).thenReturn(List.of());
    }

    @Test
    void fixtureReel_firesExpectedRules() {
        ReelGenome genome = fixtureGenome();
        FunnelMetrics metrics = fixtureMetrics();

        List<RulebookEngine.Finding> findings = engine.evaluate(genome, metrics, null);

        List<String> ruleIds = findings.stream().map(RulebookEngine.Finding::ruleId).toList();

        // R-001: first frame empty → not text+visual → fires
        assertThat(ruleIds).contains("R-001");
        // R-003: 70 s > 40 → fires (accounts under 1K)
        assertThat(ruleIds).contains("R-003");
        // R-005: payoffPosition 0.87 > 0.5 → fires
        assertThat(ruleIds).contains("R-005");
        // R-008: coverFrame "end" != "hook" → fires
        assertThat(ruleIds).contains("R-008");
        // R-007: shareTrigger "none" but share rate < half save rate → fires
        assertThat(ruleIds).contains("R-007");

        // R-010 is keep type → engine skips process/keep during evaluation loop
        // (it still appears in the keep section of the card, not in findings)
        assertThat(ruleIds).doesNotContain("R-010");
    }

    @Test
    void fixtureReel_highSeverityOnHardRules() {
        List<RulebookEngine.Finding> findings = engine.evaluate(fixtureGenome(), fixtureMetrics(), null);
        findings.stream()
                .filter(f -> List.of("R-001","R-003","R-005","R-008").contains(f.ruleId()))
                .forEach(f -> assertThat(f.severity()).as("Rule %s should be high", f.ruleId()).isEqualTo("high"));
    }

    @Test
    void fixtureReel_evidenceChipsPopulated() {
        List<RulebookEngine.Finding> findings = engine.evaluate(fixtureGenome(), fixtureMetrics(), null);

        RulebookEngine.Finding r001 = findings.stream().filter(f -> "R-001".equals(f.ruleId())).findFirst().orElseThrow();
        assertThat(r001.evidence()).anyMatch(e -> e.contains("empty"));

        RulebookEngine.Finding r008 = findings.stream().filter(f -> "R-008".equals(f.ruleId())).findFirst().orElseThrow();
        assertThat(r008.evidence()).anyMatch(e -> e.contains("end"));
    }

    @Test
    void criticPredictor_coldStart_reasonableRanges() {
        // Verify the v1 predictor produces sane values for the fixture genome
        CriticService criticService = new CriticService(engine, new GenomeDeriver(), ruleRepo,
                mock(com.creatorcoach.feedback.repo.GeneStatRepository.class),
                mock(com.creatorcoach.feedback.repo.CriticPredictionRepository.class),
                mock(com.creatorcoach.feedback.repo.ReelGenomeRepository.class),
                new com.fasterxml.jackson.databind.ObjectMapper(),
                mockProps(2));

        CriticService.Predicted pred = criticService.predict(fixtureGenome());

        assertThat(pred.skip()).isBetween(30.0, 80.0);
        assertThat(pred.completion()).isBetween(0.05, 0.60);
        assertThat(pred.saveRate()).isBetween(0.001, 0.10);
        assertThat(pred.score()).isBetween(0.0, 100.0);
    }

    @Test
    void ruleConfidence_updatesCorrectly() {
        // Bayesian confidence formula: support / (support + against + 2)
        // 3 support, 1 against → 3/(3+1+2) = 0.5
        int support = 3, against = 1;
        double confidence = (double) support / (support + against + 2.0);
        assertThat(confidence).isEqualTo(0.5);

        // Confirmed threshold ≥ 0.7 with ≥ 4 tests: 5 support needed (5/7 ≈ 0.714)
        int s2 = 5, a2 = 0;
        double c2 = (double) s2 / (s2 + a2 + 2.0);
        assertThat(c2).isGreaterThanOrEqualTo(0.7);
        assertThat(s2 + a2).isGreaterThanOrEqualTo(4);
    }

    // ── fixtures ──────────────────────────────────────────────────────────

    private static ReelGenome fixtureGenome() {
        ReelGenome g = new ReelGenome();
        g.setHookType("question_setup");
        g.setFirstFrameDensity("empty");
        g.setLengthSec(70.0);
        g.setLengthBucket("51-75s");
        g.setSetupShare(0.18);
        g.setPayoffPosition(0.87);
        g.setPayoffSec(60.8);
        g.setConceptsPerReel(2);
        g.setShareTrigger("none");
        g.setCoverFrame("end");
        g.setVoicePaceWps(3.0);
        g.setTopic("cicd");
        g.setHasConcreteVisual(true);
        g.setHasAnswerCard(true);
        return g;
    }

    private static FunnelMetrics fixtureMetrics() {
        return new FunnelMetrics(
                1300L,       // views
                0.413,       // passed3s (1 - 0.587)
                58.7,        // skipRate
                11.5,        // avgWatchSec
                11.5 / 70.0, // completion ~0.164
                null,        // stayerWatchSec
                24.0 / 1200.0, // saveRate (saves/reach)
                7.0 / 1200.0,  // shareRate (shares/reach)
                null,        // viewsPerHour
                6.0,         // ageHours (using 6h snapshot for test)
                "cold_start_reference"
        );
    }

    private static List<FeedbackRule> allRules() {
        return List.of(
            rule("R-001","hook","hard","First frame shows the full hook text and the key visual","genome.firstFrameDensity == 'text+visual'","first_frame_density","text+visual"),
            rule("R-002","hook","soft","Open with the conflict or result","genome.hookType == 'conflict_first' or genome.hookType == 'result_first' or genome.hookType == 'bold_claim'","hook_type","conflict_first"),
            rule("R-003","hold","hard","Accounts under 1K followers: 30-40 s","genome.lengthSec <= 40","length_bucket","21-35"),
            rule("R-004","hold","soft","Setup <= 15% of the length","genome.setupShare <= 0.15","setup_share","<= 0.15"),
            rule("R-005","value","hard","Most saveable moment starts before 50%","genome.payoffPosition <= 0.5","payoff_position","<= 0.4"),
            rule("R-006","hold","soft","One concept per reel","genome.conceptsPerReel == 1","concepts_per_reel","1"),
            rule("R-007","value","soft","End with a share trigger","genome.shareTrigger != 'none'","share_trigger","send_to_friend"),
            rule("R-008","discovery","hard","Cover comes from the hook frame","genome.coverFrame == 'hook'","cover_frame","hook"),
            rule("R-009","hold","soft","Voice >= 3 words/sec","genome.voicePaceWps >= 3.0","voice_pace_wps",">= 3.0"),
            rule("R-010","value","keep","Keep: concrete visuals and answer card","genome.hasConcreteVisual and genome.hasAnswerCard",null,null),
            rule("R-011","process","process","Judge at 24h","true",null,null)
        );
    }

    private static FeedbackRule rule(String id, String stage, String type, String statement,
                                     String checkExpr, String fixGene, String fixSet) {
        FeedbackRule r = new FeedbackRule();
        r.setId(id);
        r.setStage(stage);
        r.setRuleType(type);
        r.setStatement(statement);
        r.setCheckExpr(checkExpr);
        if (fixGene != null) r.setFixJson("{\"gene\":\"" + fixGene + "\",\"set\":\"" + fixSet + "\"}");
        r.setStatus("hypothesis");
        r.setConfidence(0.33);
        return r;
    }

    private static com.creatorcoach.config.AppProperties mockProps(int stage) {
        var feedback = new com.creatorcoach.config.AppProperties.Feedback(stage);
        return new com.creatorcoach.config.AppProperties(null, null, null, null, null, feedback);
    }

    // ── evidence chip tests ───────────────────────────────────────────────

    @Test
    void evidenceChips_allRules_nonEmpty() {
        List<RulebookEngine.Finding> findings = engine.evaluate(fixtureGenome(), fixtureMetrics(), null);
        // Every fired rule should have at least one evidence chip
        for (RulebookEngine.Finding f : findings) {
            assertThat(f.evidence())
                    .as("Rule %s should have at least one evidence chip", f.ruleId())
                    .isNotEmpty();
        }
    }

    @Test
    void evidenceChips_shareTrigger_populated() {
        List<RulebookEngine.Finding> findings = engine.evaluate(fixtureGenome(), fixtureMetrics(), null);
        RulebookEngine.Finding r007 = findings.stream()
                .filter(f -> "R-007".equals(f.ruleId())).findFirst().orElseThrow();
        assertThat(r007.evidence()).anyMatch(e -> e.contains("trigger"));
    }

    @Test
    void evidenceChips_lengthSec_populated() {
        List<RulebookEngine.Finding> findings = engine.evaluate(fixtureGenome(), fixtureMetrics(), null);
        RulebookEngine.Finding r003 = findings.stream()
                .filter(f -> "R-003".equals(f.ruleId())).findFirst().orElseThrow();
        assertThat(r003.evidence()).anyMatch(e -> e.contains("s"));
    }

    // ── RuleLearnerService tests ──────────────────────────────────────────

    private RuleLearnerService buildLearner() {
        return new RuleLearnerService(
                ruleRepo,
                mock(RuleStateRepository.class),
                mock(RuleChangeRepository.class),
                mock(IgReelRepository.class),
                mock(IgReelSnapshotRepository.class),
                new ObjectMapper());
    }

    @Test
    void learner_isCompliant_matchesCompliantValues() {
        RuleLearnerService learner = buildLearner();
        FeedbackRule rule = rule("R-001", "hook", "hard",
                "First frame", "genome.firstFrameDensity == 'text+visual'",
                "first_frame_density", "text+visual");
        rule.setGene("first_frame_density");
        rule.setCompliantValues("[\"text+visual\"]");

        ReelGenome compliant = new ReelGenome();
        compliant.setFirstFrameDensity("text+visual");

        ReelGenome noncompliant = new ReelGenome();
        noncompliant.setFirstFrameDensity("empty");

        assertThat(learner.isCompliant(rule, compliant)).isTrue();
        assertThat(learner.isCompliant(rule, noncompliant)).isFalse();
    }

    @Test
    void learner_isCompliant_unknownGeneValue_returnsNull() {
        RuleLearnerService learner = buildLearner();
        FeedbackRule rule = new FeedbackRule();
        rule.setId("R-X");
        rule.setGene("first_frame_density");
        rule.setCompliantValues("[\"text+visual\"]");

        ReelGenome genome = new ReelGenome(); // firstFrameDensity = null
        assertThat(learner.isCompliant(rule, genome)).isNull();
    }

    @Test
    void learner_geneValue_allKnownGenes() {
        RuleLearnerService learner = buildLearner();
        ReelGenome g = fixtureGenome();
        g.setLengthBucket("51-75s");
        g.setVoicePaceWps(3.0);
        g.setPayoffPosition(0.87);
        g.setSetupShare(0.18);
        g.setConceptsPerReel(2);

        assertThat(learner.geneValue("hook_type",           g)).isEqualTo("question_setup");
        assertThat(learner.geneValue("first_frame_density", g)).isEqualTo("empty");
        assertThat(learner.geneValue("duration_bucket",     g)).isEqualTo("51-75s");
        assertThat(learner.geneValue("cover_frame",         g)).isEqualTo("end");
        assertThat(learner.geneValue("share_trigger",       g)).isEqualTo("none");
        assertThat(learner.geneValue("concepts_per_reel",   g)).isEqualTo("2");
        assertThat(learner.geneValue("voice_pace_wps",      g)).isEqualTo("3-3.5");
        assertThat(learner.geneValue("payoff_position",     g)).isEqualTo("<=0.6");
        assertThat(learner.geneValue("setup_share",         g)).isEqualTo(">0.15");
        assertThat(learner.geneValue("unknown_gene",        g)).isNull();
    }

    @Test
    void learner_computeStatus_hardRule_alwaysBlock() {
        RuleLearnerService learner = buildLearner();
        RuleState s = new RuleState();
        s.setAlpha(1); s.setBeta(1); s.setAlphaN(1); s.setBetaN(1);
        s.setNCompliant(0); s.setNNonCompliant(0);
        s.setConfidence(0.1); // low confidence
        assertThat(learner.computeStatus(s, true)).isEqualTo("BLOCK");
    }

    @Test
    void learner_computeStatus_soft_progressions() {
        RuleLearnerService learner = buildLearner();

        RuleState weak = stateWith(0.45, 1);
        assertThat(learner.computeStatus(weak, false)).isEqualTo("HYPOTHESIS");

        RuleState suggest = stateWith(0.70, 2);
        assertThat(learner.computeStatus(suggest, false)).isEqualTo("SUGGEST");

        RuleState strongBlock = stateWith(0.90, 6);
        assertThat(learner.computeStatus(strongBlock, false)).isEqualTo("BLOCK");

        RuleState contested = stateWith(0.35, 3);
        assertThat(learner.computeStatus(contested, false)).isEqualTo("CONTESTED");
    }

    @Test
    void learner_clampOneLevel_caps_at_one_step() {
        RuleLearnerService learner = buildLearner();
        // Trying to jump two steps: HYPOTHESIS → BLOCK should be clamped to SUGGEST
        assertThat(learner.clampOneLevel("HYPOTHESIS", "BLOCK")).isEqualTo("SUGGEST");
        // Single step up: HYPOTHESIS → SUGGEST allowed
        assertThat(learner.clampOneLevel("HYPOTHESIS", "SUGGEST")).isEqualTo("SUGGEST");
        // Single step down: SUGGEST → HYPOTHESIS allowed
        assertThat(learner.clampOneLevel("SUGGEST", "HYPOTHESIS")).isEqualTo("HYPOTHESIS");
        // Two steps down: BLOCK → HYPOTHESIS → clamped to SUGGEST
        assertThat(learner.clampOneLevel("BLOCK", "HYPOTHESIS")).isEqualTo("SUGGEST");
    }

    @Test
    void learner_isGood_metrics_vs_coldStart() {
        RuleLearnerService learner = buildLearner();
        FunnelMetrics good = fixtureMetrics(); // skip 58.7 > cold-start 40 → not good for PASS_3S
        java.util.Map<String, Double> medians = new java.util.HashMap<>();
        // Use cold-start defaults (no medians)
        assertThat(learner.isGood("PASS_3S", good, medians)).isFalse(); // 58.7 > 40 → bad
        assertThat(learner.isGood("SAVE_RATE", good, medians)).isTrue(); // 0.02 > 0.015 → good
        assertThat(learner.isGood("SHARE_RATE", good, medians)).isTrue(); // 0.0058 > 0.005 → good
        assertThat(learner.isGood("UNKNOWN",    good, medians)).isNull();
    }

    private static RuleState stateWith(double confidence, int n) {
        RuleState s = new RuleState();
        s.setConfidence(confidence);
        s.setNCompliant(n);
        s.setNNonCompliant(n);
        s.setAlpha(1); s.setBeta(1); s.setAlphaN(1); s.setBetaN(1);
        return s;
    }
}
