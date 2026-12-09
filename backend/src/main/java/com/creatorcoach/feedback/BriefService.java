package com.creatorcoach.feedback;

import com.creatorcoach.feedback.domain.AnalysisReport;
import com.creatorcoach.feedback.domain.Brief;
import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.GeneStat;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.feedback.repo.BriefRepository;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.creatorcoach.feedback.repo.GeneStatRepository;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Generator (G): builds the next-reel brief following the spec's next_brief() algorithm.
 *
 * Stage 1: returns diff + testing_gene with static Thompson samples (uniform random).
 * Stage 2+: uses Beta/Normal posteriors from GeneStat for Thompson sampling.
 */
@Service
public class BriefService {

    private static final Logger log = LoggerFactory.getLogger(BriefService.class);

    // Genes the bandit may explore; genes locked by confirmed hard rules are skipped.
    private static final List<String> EXPLORABLE_GENES = List.of(
            "hook_type", "first_frame_density", "length_bucket",
            "payoff_position", "concepts_per_reel", "analogy",
            "share_trigger", "cover_frame", "voice_pace_wps");

    private static final Map<String, List<String>> GENE_OPTIONS = Map.of(
            "hook_type",          List.of("question_setup","conflict_first","bold_claim","result_first","myth_bust"),
            "first_frame_density",List.of("empty","text_only","text+visual"),
            "length_bucket",      List.of("<=20s","21-35s","36-50s","51-75s",">75s"),
            "payoff_position",    List.of("<=0.3","<=0.4","<=0.5","<=0.6"),
            "concepts_per_reel",  List.of("1","2","3+"),
            "analogy",            List.of("none","everyday","desi_story"),
            "share_trigger",      List.of("none","tag_a_friend","send_to_someone"),
            "cover_frame",        List.of("hook","mid","end"),
            "voice_pace_wps",     List.of("<2.5","2.5-3","3-3.5",">3.5")
    );

    private final IgReelRepository reels;
    private final ReelGenomeRepository genomes;
    private final FeedbackRuleRepository rules;
    private final GeneStatRepository geneStats;
    private final AnalysisReportRepository analysisReports;
    private final BriefRepository briefs;
    private final CriticService critic;
    private final ObjectProvider<ChatModel> chatModel;
    private final ObjectMapper json;
    private final Random rng = new Random();

    public BriefService(IgReelRepository reels, ReelGenomeRepository genomes,
                        FeedbackRuleRepository rules, GeneStatRepository geneStats,
                        AnalysisReportRepository analysisReports, BriefRepository briefs,
                        CriticService critic, ObjectProvider<ChatModel> chatModel, ObjectMapper json) {
        this.reels = reels;
        this.genomes = genomes;
        this.rules = rules;
        this.geneStats = geneStats;
        this.analysisReports = analysisReports;
        this.briefs = briefs;
        this.critic = critic;
        this.chatModel = chatModel;
        this.json = json;
    }

    /**
     * Generates the next-reel brief for a given account.
     * @param accountId which creator
     * @param topic     optional topic filter (e.g. "cicd"); null = best overall
     */
    @Transactional
    public Brief generate(Long accountId, String topic) {
        // 1. Base genome: best reel in topic family (highest 24h analysis score), else default
        ReelGenome base = bestGenome(accountId, topic);
        // Carry forward the requested topic even when falling back to default genome
        if (base.getTopic() == null && topic != null && !topic.isBlank()) base.setTopic(topic);
        ReelGenome genome = copy(base);

        // 2. Apply confirmed hard rules
        for (FeedbackRule rule : rules.findByRuleTypeAndStatus("hard", "confirmed")) {
            applyHardRule(genome, rule);
        }

        // 3. Apply high-severity fixes from last 24h analysis on the best reel
        if (base.getReel() != null) {
            analysisReports.findByReelIdAndHours(base.getReel().getId(), 24).ifPresent(report ->
                applyHighFixes(genome, report));
        }

        // 4. Thompson-sample one gene to explore
        String testingGene = thomsonSampleGene(genome);
        if (testingGene != null) {
            String bestOption = thomsonSampleOption(testingGene, genome);
            applyGeneOption(genome, testingGene, bestOption);
        }

        // 5. Diff vs base
        ObjectNode diff = diff(base, genome);

        // 6. Persist
        Brief brief = new Brief();
        brief.setBaseReel(base.getReel());
        brief.setGenomeJson(toJson(genome));
        brief.setChangedJson(diff.isEmpty() ? null : diff.toString());
        brief.setTestingGene(testingGene);
        brief.setHookOptions(hookOptions(genome));
        brief.setTopic(genome.getTopic());
        brief.setStatus("draft");
        brief.setCreatedAt(Instant.now());
        Brief saved = briefs.save(brief);
        log.info("Brief {} generated: testing_gene={}, {} changes", saved.getId(), testingGene, diff.size());
        return saved;
    }

    // ── step 1: base genome ───────────────────────────────────────────────

    private ReelGenome bestGenome(Long accountId, String topic) {
        List<ReelGenome> candidates = new ArrayList<>();
        for (var reel : reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                accountId, -1L, PageRequest.of(0, 50))) {
            genomes.findByReelId(reel.getId()).ifPresent(g -> {
                if (topic == null || topic.isBlank() || topic.equalsIgnoreCase(g.getTopic())) {
                    candidates.add(g);
                }
            });
        }

        // Pick the one with the highest 24h analysis score
        return candidates.stream()
                .filter(g -> g.getReel() != null)
                .max(Comparator.comparingInt(g ->
                        analysisReports.findByReelIdAndHours(g.getReel().getId(), 24)
                                .map(r -> scoreFromJson(r.getReportJson()))
                                .orElse(0)))
                .orElseGet(this::defaultGenome);
    }

    private int scoreFromJson(String reportJson) {
        try {
            return json.readTree(reportJson).path("verdict").path("score").asInt(0);
        } catch (Exception e) { return 0; }
    }

    private ReelGenome defaultGenome() {
        ReelGenome g = new ReelGenome();
        g.setHookType("conflict_first");
        g.setFirstFrameDensity("text+visual");
        g.setLengthBucket("21-35s");
        g.setLengthSec(30.0);
        g.setPayoffPosition(0.4);
        g.setConceptsPerReel(1);
        g.setShareTrigger("none");
        g.setCoverFrame("hook");
        g.setVoicePaceWps(3.0);
        return g;
    }

    // ── step 2: apply confirmed hard rules ────────────────────────────────

    private void applyHardRule(ReelGenome g, FeedbackRule rule) {
        if (rule.getFixJson() == null) return;
        try {
            JsonNode fix = json.readTree(rule.getFixJson());
            String gene = fix.path("gene").asText(null);
            String set  = fix.path("set").asText(null);
            if (gene == null || set == null) return;
            switch (gene) {
                case "first_frame_density" -> g.setFirstFrameDensity(set);
                case "cover_frame"         -> g.setCoverFrame(set);
                case "hook_type"           -> g.setHookType(set);
                case "concepts_per_reel"   -> g.setConceptsPerReel(parseIntSafe(set));
            }
        } catch (Exception ignored) {}
    }

    // ── step 3: apply high fixes from last analysis ───────────────────────

    private void applyHighFixes(ReelGenome genome, AnalysisReport report) {
        try {
            JsonNode card = json.readTree(report.getReportJson());
            for (JsonNode fix : card.path("fixes")) {
                if (!"high".equals(fix.path("severity").asText())) continue;
                String ruleId = fix.path("rule").asText();
                rules.findById(ruleId).ifPresent(r -> applyHardRule(genome, r));
            }
        } catch (Exception ignored) {}
    }

    // ── step 4: Thompson sampling ─────────────────────────────────────────

    private String thomsonSampleGene(ReelGenome genome) {
        // Find genes not locked by confirmed hard rules
        Set<String> lockedGenes = new HashSet<>();
        rules.findByRuleTypeAndStatus("hard", "confirmed").forEach(r -> {
            if (r.getFixJson() != null) {
                try { lockedGenes.add(json.readTree(r.getFixJson()).path("gene").asText()); } catch (Exception ignored) {}
            }
        });

        List<String> candidates = EXPLORABLE_GENES.stream()
                .filter(g -> !lockedGenes.contains(g))
                .toList();
        if (candidates.isEmpty()) return null;

        // Pick the gene with the highest expected Thompson sample gain
        // (how much improvement we expect from switching the best option vs current)
        return candidates.stream()
                .max(Comparator.comparingDouble(gene -> expectedGain(gene, genome)))
                .orElse(candidates.get(rng.nextInt(candidates.size())));
    }

    private double expectedGain(String gene, ReelGenome genome) {
        String current = currentOption(gene, genome);
        List<String> options = GENE_OPTIONS.getOrDefault(gene, List.of());
        if (options.size() <= 1) return 0;

        // Sample each option's posterior and return max - current
        double currentSample = thompsonSample(gene, current);
        double bestOtherSample = options.stream()
                .filter(o -> !o.equals(current))
                .mapToDouble(o -> thompsonSample(gene, o))
                .max().orElse(0);
        return bestOtherSample - currentSample;
    }

    private String thomsonSampleOption(String gene, ReelGenome genome) {
        List<String> options = GENE_OPTIONS.getOrDefault(gene, List.of());
        if (options.isEmpty()) return null;
        return options.stream()
                .max(Comparator.comparingDouble(o -> thompsonSample(gene, o)))
                .orElse(options.get(0));
    }

    private double thompsonSample(String gene, String option) {
        if (option == null) return 0;
        return geneStats.findByGeneAndOptionValue(gene, option)
                .map(gs -> {
                    // Beta posterior sample for rates; Normal for others
                    double alpha = gs.getAlphaParam();
                    double beta  = gs.getBetaParam();
                    // Approximate Beta sample via mean + noise proportional to variance
                    double mean = alpha / (alpha + beta);
                    double var  = (alpha * beta) / (Math.pow(alpha + beta, 2) * (alpha + beta + 1));
                    return mean + rng.nextGaussian() * Math.sqrt(var);
                })
                .orElse(rng.nextDouble() * 0.1); // uninformative prior: uniform noise
    }

    private String currentOption(String gene, ReelGenome g) {
        return switch (gene) {
            case "hook_type"           -> g.getHookType();
            case "first_frame_density" -> g.getFirstFrameDensity();
            case "length_bucket"       -> g.getLengthBucket();
            case "cover_frame"         -> g.getCoverFrame();
            case "share_trigger"       -> g.getShareTrigger();
            case "analogy"             -> g.getAnalogy();
            case "concepts_per_reel"   -> g.getConceptsPerReel() == null ? null : String.valueOf(g.getConceptsPerReel());
            default                    -> null;
        };
    }

    private void applyGeneOption(ReelGenome g, String gene, String option) {
        if (option == null) return;
        switch (gene) {
            case "hook_type"           -> g.setHookType(option);
            case "first_frame_density" -> g.setFirstFrameDensity(option);
            case "length_bucket"       -> g.setLengthBucket(option);
            case "cover_frame"         -> g.setCoverFrame(option);
            case "share_trigger"       -> g.setShareTrigger(option);
            case "analogy"             -> g.setAnalogy(option);
            case "concepts_per_reel"   -> g.setConceptsPerReel(parseIntSafe(option));
        }
    }

    // ── diff ──────────────────────────────────────────────────────────────

    private ObjectNode diff(ReelGenome base, ReelGenome next) {
        ObjectNode d = json.createObjectNode();
        diffStr(d, "hook_type",           base.getHookType(),           next.getHookType());
        diffStr(d, "first_frame_density", base.getFirstFrameDensity(), next.getFirstFrameDensity());
        diffStr(d, "length_bucket",       base.getLengthBucket(),       next.getLengthBucket());
        diffStr(d, "cover_frame",         base.getCoverFrame(),         next.getCoverFrame());
        diffStr(d, "share_trigger",       base.getShareTrigger(),       next.getShareTrigger());
        diffStr(d, "analogy",             base.getAnalogy(),            next.getAnalogy());
        if (!Objects.equals(base.getConceptsPerReel(), next.getConceptsPerReel()))
            d.put("concepts_per_reel", next.getConceptsPerReel());
        if (!Objects.equals(base.getPayoffPosition(), next.getPayoffPosition()))
            d.put("payoff_position", next.getPayoffPosition());
        return d;
    }

    private void diffStr(ObjectNode d, String key, String a, String b) {
        if (!Objects.equals(a, b) && b != null) d.put(key, b);
    }

    // ── hook options — fully LLM-generated ───────────────────────────────

    String hookOptions(ReelGenome g) {
        String topic    = orElse(g.getTopic(), "this topic");
        String hookType = orElse(g.getHookType(), "question_setup");

        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            log.info("No LLM configured — hook options skipped. Set AI_CHAT_PROVIDER=openai to enable.");
            try { return json.writeValueAsString(List.of()); } catch (Exception e) { return "[]"; }
        }

        try {
            String prompt = """
                    You are a Hinglish Instagram Reels coach.
                    Write exactly 3 hook lines for a short Reel (30–60 s) about: %s

                    Hook style to use: %s
                      conflict_first  = open with a real failure, outage, or painful mistake
                      result_first    = open with the surprising outcome or win first
                      bold_claim      = a punchy, counterintuitive statement
                      question_setup  = a question that creates instant curiosity
                      myth_bust       = debunk a belief most people hold

                    Rules:
                    - Each line must be under 15 words.
                    - Write in Hinglish (natural mix of Hindi words and English tech terms).
                    - Make the lines specific to the topic — do NOT write generic lines.
                    - No hashtags, emojis, or quotation marks inside the lines.
                    - Return ONLY a valid JSON array of 3 strings. Nothing else.

                    Example output for topic "kubernetes" and style "conflict_first":
                    ["Pod crash hua 2 AM pe — koi alarm nahi tha.", "Kubernetes ne hamare 3 hours bachaye jab server gira.", "Deployment fail — aur main production mein tha."]
                    """.formatted(topic, hookType);

            String raw = ChatClient.create(model).prompt().user(prompt).call().content();
            int start = raw.indexOf('['), end = raw.lastIndexOf(']');
            if (start >= 0 && end > start) {
                String arr = raw.substring(start, end + 1);
                JsonNode node = json.readTree(arr);
                if (node.isArray() && node.size() >= 3) return arr;
            }
            log.warn("LLM returned unexpected hook format: {}", raw.substring(0, Math.min(200, raw.length())));
        } catch (Exception e) {
            log.warn("LLM hook generation failed: {}", e.getMessage());
        }
        try { return json.writeValueAsString(List.of()); } catch (Exception e) { return "[]"; }
    }

    // ── genome serialiser ─────────────────────────────────────────────────

    private String toJson(ReelGenome g) {
        ObjectNode n = json.createObjectNode();
        if (g.getHookType() != null)           n.put("hook_type", g.getHookType());
        if (g.getFirstFrameDensity() != null)  n.put("first_frame_density", g.getFirstFrameDensity());
        if (g.getLengthBucket() != null)       n.put("length_bucket", g.getLengthBucket());
        if (g.getLengthSec() != null)          n.put("length_sec", g.getLengthSec());
        if (g.getSetupShare() != null)         n.put("setup_share", g.getSetupShare());
        if (g.getPayoffPosition() != null)     n.put("payoff_position", g.getPayoffPosition());
        if (g.getConceptsPerReel() != null)    n.put("concepts_per_reel", g.getConceptsPerReel());
        if (g.getShareTrigger() != null)       n.put("share_trigger", g.getShareTrigger());
        if (g.getCoverFrame() != null)         n.put("cover_frame", g.getCoverFrame());
        if (g.getAnalogy() != null)            n.put("analogy", g.getAnalogy());
        if (g.getVoicePaceWps() != null)       n.put("voice_pace_wps", g.getVoicePaceWps());
        if (g.getTopic() != null)              n.put("topic", g.getTopic());
        return n.toString();
    }

    private ReelGenome copy(ReelGenome src) {
        ReelGenome g = new ReelGenome();
        g.setReel(src.getReel());
        g.setHookType(src.getHookType());
        g.setFirstFrameDensity(src.getFirstFrameDensity());
        g.setLengthSec(src.getLengthSec());
        g.setLengthBucket(src.getLengthBucket());
        g.setSetupShare(src.getSetupShare());
        g.setPayoffPosition(src.getPayoffPosition());
        g.setPayoffSec(src.getPayoffSec());
        g.setConceptsPerReel(src.getConceptsPerReel());
        g.setAnalogy(src.getAnalogy());
        g.setShareTrigger(src.getShareTrigger());
        g.setVoicePaceWps(src.getVoicePaceWps());
        g.setMaxHoldSec(src.getMaxHoldSec());
        g.setCoverFrame(src.getCoverFrame());
        g.setTopic(src.getTopic());
        g.setHasConcreteVisual(src.getHasConcreteVisual());
        g.setHasAnswerCard(src.getHasAnswerCard());
        return g;
    }

    private static String orElse(String v, String def) { return v != null ? v : def; }
    private static Integer parseIntSafe(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "").substring(0, 1)); } catch (Exception e) { return null; }
    }
}
