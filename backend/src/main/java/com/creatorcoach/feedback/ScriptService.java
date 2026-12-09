package com.creatorcoach.feedback;

import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Two-step pipeline:
 *
 *  1. generateScript(): Groq writes a scene-by-scene script in a simplified JSON format.
 *  2. toStoryboard():   Converts that script JSON into a valid Reel Studio storyboard
 *                       (scenes + voice_lines) that the render-worker can process.
 *
 * Supported scene types (matching render-worker scenes.py):
 *   interview_hook, concept_title, info_steps, save_cta, outro
 */
@Service
public class ScriptService {

    private static final Logger log = LoggerFactory.getLogger(ScriptService.class);

    public record ScriptRequest(
            String topic,
            String angle,          // specific angle / sub-topic
            String hookType,       // conflict_first | result_first | bold_claim | question_setup | myth_bust
            String hookLine,       // suggested hook line (from idea generator or user)
            List<String> keyPoints, // 3-5 key points to cover
            int targetDurationSec, // 30-60 seconds
            Long accountId
    ) {}

    public record GeneratedScript(
            String title,
            String topic,
            JsonNode storyboard,   // Reel Studio storyboard JSON
            JsonNode voiceLines    // voice line array for Reel Studio
    ) {}

    private final ObjectProvider<ChatModel> chatModel;
    private final FeedbackRuleRepository rules;
    private final ReelGenomeRepository genomes;
    private final IgReelRepository reels;
    private final AnalysisReportRepository analysisReports;
    private final ObjectMapper json;

    public ScriptService(ObjectProvider<ChatModel> chatModel, FeedbackRuleRepository rules,
                         ReelGenomeRepository genomes, IgReelRepository reels,
                         AnalysisReportRepository analysisReports, ObjectMapper json) {
        this.chatModel = chatModel;
        this.rules = rules;
        this.genomes = genomes;
        this.reels = reels;
        this.analysisReports = analysisReports;
        this.json = json;
    }

    public GeneratedScript generate(ScriptRequest req) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) throw new IllegalStateException("No LLM configured. Set AI_CHAT_PROVIDER=openai.");

        log.info("Generating script: topic={} angle={} duration={}s", req.topic(), req.angle(), req.targetDurationSec());

        // Step 1: Generate scene outline (small, fast)
        List<SceneOutline> outline = generateOutline(model, req);
        log.info("Outline: {} scenes", outline.size());

        // Step 2: Expand outline into full storyboard with voice lines
        JsonNode scriptJson = expandToScript(model, req, outline);
        return toStoryboard(scriptJson, req.topic());
    }

    // ── step 1: outline ───────────────────────────────────────────────────

    record SceneOutline(String type, int durationSec, String title, String voiceSummary) {}

    private List<SceneOutline> generateOutline(ChatModel model, ScriptRequest req) {
        String prompt = """
                Write a scene outline for a %d-second Hinglish tech reel.
                Topic: %s — %s
                Hook style: %s
                Key points: %s

                Return a JSON array of scenes. Each scene:
                {"type":"interview_hook|concept_title|info_steps|save_cta|outro",
                 "durationSec":5,
                 "title":"scene title",
                 "voiceSummary":"one sentence what is said"}

                Scenes must add up to %d seconds total. Use ONLY these types.
                Return ONLY valid JSON array, no explanation.
                """.formatted(req.targetDurationSec(), req.topic(), req.angle(), req.hookType(),
                req.keyPoints() == null ? "AI decides" : String.join(", ", req.keyPoints()),
                req.targetDurationSec());

        try {
            String raw = ChatClient.create(model).prompt().user(prompt).call().content();
            log.debug("Outline raw ({} chars): {}", raw.length(), raw.substring(0, Math.min(600, raw.length())));
            JsonNode arr = extractArray(raw);
            List<SceneOutline> out = new ArrayList<>();
            for (JsonNode n : arr) {
                out.add(new SceneOutline(
                        n.path("type").asText("info_steps"),
                        n.path("durationSec").asInt(6),
                        n.path("title").asText(""),
                        n.path("voiceSummary").asText("")));
            }
            return out;
        } catch (Exception e) {
            log.warn("Outline generation failed: {}", e.getMessage());
            // Fallback outline
            return List.of(
                new SceneOutline("interview_hook", 5, "Hook", "Hook question"),
                new SceneOutline("concept_title", 5, "Concept", "Main concept"),
                new SceneOutline("info_steps", 20, "Explanation", "Key steps"),
                new SceneOutline("save_cta", 4, "Save CTA", "Save karo"),
                new SceneOutline("outro", 6, "Summary", "Summary points"));
        }
    }

    // ── step 2: expand to full script ─────────────────────────────────────

    /**
     * Expand outline scenes one at a time to stay within Groq free-tier OTPM limits.
     * Each call generates one scene's params + voice lines (~150-200 tokens output).
     */
    private JsonNode expandToScript(ChatModel model, ScriptRequest req, List<SceneOutline> outline) {
        ArrayNode scenes = json.createArrayNode();
        ArrayNode allVoiceLines = json.createArrayNode();
        String reelTitle = req.topic() + ": " + req.angle();

        for (int i = 0; i < outline.size(); i++) {
            SceneOutline o = outline.get(i);
            ObjectNode sceneNode = expandScene(model, req, i, o);
            scenes.add(sceneNode);

            // Extract voice lines
            if (sceneNode.has("voiceLine")) {
                allVoiceLines.add(buildVoiceLine(i, 0.3, sceneNode.get("voiceLine")));
            }
            if (sceneNode.has("voiceLines") && sceneNode.get("voiceLines").isArray()) {
                for (JsonNode vl : sceneNode.get("voiceLines")) {
                    double offset = vl.path("offsetSec").asDouble(0.3);
                    allVoiceLines.add(buildVoiceLine(i, offset, vl));
                }
            }
        }

        ObjectNode result = json.createObjectNode();
        result.put("title", reelTitle);
        result.set("scenes", scenes);
        result.set("voiceLines", allVoiceLines);
        return result;
    }

    private ObjectNode expandScene(ChatModel model, ScriptRequest req, int idx, SceneOutline o) {
        String templateHint = switch (o.type()) {
            case "interview_hook"  -> """
                    {"sceneIndex":%d,"type":"interview_hook","durationSec":%d,
                    "params":{"question":"Hinglish question","answer":"short teaser answer"},
                    "voiceLine":{"text":"Devanagari text","caption":"Roman Hinglish"}}
                    """.formatted(idx, o.durationSec());
            case "concept_title"  -> """
                    {"sceneIndex":%d,"type":"concept_title","durationSec":%d,
                    "params":{"kicker":"CONCEPT","title":"Title","subtitle":"Subtitle"},
                    "voiceLine":{"text":"Devanagari","caption":"Roman"}}
                    """.formatted(idx, o.durationSec());
            case "info_steps"     -> """
                    {"sceneIndex":%d,"type":"info_steps","durationSec":%d,
                    "params":{"kicker":"HOW IT WORKS","title":"Title","steps":[{"text":"Step1"},{"text":"Step2"},{"text":"Step3"}]},
                    "voiceLines":[{"offsetSec":0.3,"text":"Devanagari","caption":"Roman"},{"offsetSec":8.0,"text":"Devanagari","caption":"Roman"}]}
                    """.formatted(idx, o.durationSec());
            case "save_cta"       -> """
                    {"sceneIndex":%d,"type":"save_cta","durationSec":%d,
                    "params":{"headline":"Save karo, kaam aayega","hint":"Next: hint"},
                    "voiceLine":{"text":"Devanagari","caption":"Roman"}}
                    """.formatted(idx, o.durationSec());
            default               -> """
                    {"sceneIndex":%d,"type":"outro","durationSec":%d,
                    "params":{"points":["Point1","Point2","Point3"],"next_text":"Next reel hint"},
                    "voiceLine":{"text":"Devanagari","caption":"Roman"}}
                    """.formatted(idx, o.durationSec());
        };

        String prompt = """
                Fill in this JSON scene for a Hinglish tech Reel about: %s — %s
                Scene purpose: %s
                Return ONLY the filled JSON, no explanation.
                Template (fill in the values):
                %s
                """.formatted(req.topic(), req.angle(), o.voiceSummary(), templateHint);

        try {
            String raw = ChatClient.create(model).prompt()
                    .options(OpenAiChatOptions.builder().maxTokens(400).build())
                    .user(prompt)
                    .call().content();
            log.debug("Scene {} raw ({} chars): {}", idx, raw.length(), raw.substring(0, Math.min(300, raw.length())));
            JsonNode parsed = extractJson(raw);
            if (parsed instanceof ObjectNode on && on.has("params")) {
                on.set("params", normalizeParams(on.get("params").deepCopy(), o.type()));
            }
            return (ObjectNode) parsed;
        } catch (Exception e) {
            log.warn("Scene {} expansion failed ({}), using outline fallback", idx, e.getMessage());
            return buildFallbackScene(idx, o);
        }
    }

    private ObjectNode buildFallbackScene(int idx, SceneOutline o) {
        ObjectNode scene = json.createObjectNode();
        scene.put("sceneIndex", idx);
        scene.put("type", o.type());
        scene.put("durationSec", o.durationSec());
        ObjectNode params = json.createObjectNode();
        params.put("title", o.title());
        switch (o.type()) {
            case "interview_hook" -> { params.put("question", o.title() + "?"); params.put("answer", "Aage dekhte hain."); }
            case "concept_title"  -> { params.put("kicker", "CONCEPT"); params.put("subtitle", o.voiceSummary()); }
            case "info_steps"     -> { params.put("kicker", "HOW IT WORKS");
                                       ArrayNode steps = params.putArray("steps");
                                       steps.addObject().put("text", o.voiceSummary()); }
            case "save_cta"       -> { params.put("headline", "Save karo!"); params.put("hint", "More coming..."); }
            case "outro"          -> { ArrayNode pts = params.putArray("points"); pts.add(o.voiceSummary()); params.put("next_text", "Follow for more!"); }
        }
        scene.set("params", params);
        ObjectNode vl = scene.putObject("voiceLine");
        vl.put("text", o.voiceSummary());
        vl.put("caption", o.voiceSummary());
        return scene;
    }

    // ── prompt ─────────────────────────────────────────────────────────────

    private JsonNode extractArray(String raw) throws Exception {
        String cleaned = raw.replaceAll("(?s)```json\\s*", "").replaceAll("```\\s*", "").strip();
        int start = cleaned.indexOf('['), end = cleaned.lastIndexOf(']');
        if (start < 0 || end <= start) throw new IllegalStateException("No JSON array");
        return json.readTree(cleaned.substring(start, end + 1));
    }

    private String buildPrompt(ScriptRequest req) {
        String confirmedRules = rules.findByStatus("confirmed").stream()
                .filter(r -> "hard".equals(r.getRuleType()))
                .map(r -> "- " + r.getStatement())
                .reduce("", (a, b) -> a + b + "\n");

        String prevPerf = bestReelSummary(req.accountId());

        return """
                You are a Hinglish Instagram Reels scriptwriter for a tech education creator (Indian devs, 18-28 year old audience).

                TASK: Write a complete, ready-to-shoot script for a %d-second Reel.

                TOPIC: %s
                ANGLE: %s
                HOOK STYLE: %s
                HOOK LINE (use this or improve it): %s
                KEY POINTS TO COVER:
                %s

                RULES TO FOLLOW (confirmed by data):
                %s
                - First frame MUST show text + visual (not empty)
                - Cover thumbnail must come from the hook frame (first scene)
                - Most saveable moment (answer card) must appear before 50%% of the video
                - Payoff (the actual answer/value) must be before the stayer drop-off

                PREVIOUS REEL PERFORMANCE CONTEXT:
                %s

                Return a JSON object with this EXACT structure (no markdown fences, no extra text):
                {
                  "title": "Short reel title for Reel Studio",
                  "scenes": [
                    {
                      "sceneIndex": 0,
                      "type": "interview_hook",
                      "durationSec": 5,
                      "params": {
                        "question": "Hook question in Hinglish",
                        "answer": "One-line answer teaser"
                      },
                      "voiceLine": {
                        "text": "Full line in Devanagari Hindi (tech words in English)",
                        "caption": "Same line in Roman script Hinglish"
                      }
                    },
                    {
                      "sceneIndex": 1,
                      "type": "concept_title",
                      "durationSec": 4,
                      "params": {
                        "kicker": "CONCEPT",
                        "title": "Analogy title",
                        "subtitle": "Subtitle in Hinglish",
                        "illustration": "belt"
                      },
                      "voiceLine": {
                        "text": "Devanagari voice line",
                        "caption": "Roman script caption"
                      }
                    },
                    {
                      "sceneIndex": 2,
                      "type": "info_steps",
                      "durationSec": 10,
                      "params": {
                        "kicker": "HOW IT WORKS",
                        "title": "Scene title",
                        "steps": [
                          {"text": "Step 1 in Hinglish"},
                          {"text": "Step 2"},
                          {"text": "Step 3"}
                        ]
                      },
                      "voiceLines": [
                        {"offsetSec": 0.3, "text": "Devanagari", "caption": "Roman"},
                        {"offsetSec": 5.0, "text": "Devanagari", "caption": "Roman"}
                      ]
                    },
                    {
                      "sceneIndex": 3,
                      "type": "save_cta",
                      "durationSec": 3,
                      "params": {
                        "headline": "Save karo, interview mein kaam aayega",
                        "hint": "Part 2 coming..."
                      },
                      "voiceLine": {
                        "text": "Devanagari",
                        "caption": "Roman"
                      }
                    },
                    {
                      "sceneIndex": 4,
                      "type": "outro",
                      "durationSec": 5,
                      "params": {
                        "points": ["Point 1", "Point 2", "Point 3"],
                        "next_text": "Next: follow-up topic hint"
                      },
                      "voiceLine": {
                        "text": "Devanagari",
                        "caption": "Roman"
                      }
                    }
                  ]
                }

                CONSTRAINTS:
                - Total duration of all scenes must sum to exactly %d seconds.
                - interview_hook comes first (the hook), outro comes last.
                - The save_cta scene should appear near 40%% of total duration.
                - Use info_steps for the main educational content (can have multiple voice lines per scene).
                - voiceLine.text: use Devanagari for Hindi words, English for tech terms.
                - voiceLine.caption: Roman script Hinglish, same meaning.
                - Each voice line should be 1-2 short sentences, natural spoken pace (~3 words/second).
                - illustration field can be: belt, split_bar, toll_booth, or omit it.
                """.formatted(
                req.targetDurationSec(), req.topic(), req.angle(), req.hookType(),
                req.hookLine() == null ? "(generate a good one)" : req.hookLine(),
                req.keyPoints() == null ? "- (AI decides)" : req.keyPoints().stream()
                        .map(p -> "- " + p).reduce("", (a, b) -> a + b + "\n"),
                confirmedRules.isBlank() ? "(none confirmed yet — apply all hypothesis rules)" : confirmedRules,
                prevPerf,
                req.targetDurationSec());
    }

    // ── storyboard converter ──────────────────────────────────────────────

    private GeneratedScript toStoryboard(JsonNode script, String topic) {
        String title = script.path("title").asText("New Reel — " + topic);

        // If expandToScript already built voiceLines array, use it directly
        JsonNode prebuiltVoiceLines = script.path("voiceLines");

        ArrayNode scenesIn = (ArrayNode) script.path("scenes");
        ArrayNode storyboardScenes = json.createArrayNode();
        ArrayNode voiceLines = json.createArrayNode();

        int totalScenes = scenesIn.size();
        for (int si = 0; si < totalScenes; si++) {
            JsonNode s = scenesIn.get(si);
            int idx = s.path("sceneIndex").asInt(si);
            String type = s.path("type").asText("info_steps");
            double dur = s.path("durationSec").asDouble(5);

            type = sanitizeType(type, idx, totalScenes);
            ObjectNode scene = json.createObjectNode();
            scene.put("type", type);
            scene.put("duration", dur);
            scene.set("params", normalizeParams(s.path("params").deepCopy(), type));
            storyboardScenes.add(scene);

            // Only extract voice lines from scene if not already pre-built
            if (!prebuiltVoiceLines.isArray()) {
                if (s.has("voiceLine") && !s.path("voiceLine").isMissingNode()) {
                    voiceLines.add(buildVoiceLine(idx, 0.3, s.path("voiceLine")));
                }
                if (s.has("voiceLines") && s.path("voiceLines").isArray()) {
                    for (JsonNode vl : s.path("voiceLines")) {
                        voiceLines.add(buildVoiceLine(idx, vl.path("offsetSec").asDouble(0.3), vl));
                    }
                }
            }
        }

        // Use pre-built voice lines if available
        if (prebuiltVoiceLines.isArray()) voiceLines = (ArrayNode) prebuiltVoiceLines;

        ObjectNode storyboard = json.createObjectNode();
        storyboard.put("title", title);
        storyboard.put("handle", "@yourhandle");
        storyboard.set("scenes", storyboardScenes);

        return new GeneratedScript(title, topic, storyboard, voiceLines);
    }

    /** Normalize params: convert string steps to {text:...} dicts, strip extra fields per scene type. */
    private static final Set<String> VALID_TYPES = Set.of(
            "interview_hook","concept_title","info_steps","save_cta","outro",
            "pipeline_steps","canary_split","autoscaling");

    private String sanitizeType(String type, int idx, int total) {
        if (VALID_TYPES.contains(type)) return type;
        // Fix common hallucinations
        if (type.contains("cta") || type.contains("share")) return "save_cta";
        if (type.contains("hook")) return "interview_hook";
        if (type.contains("outro") || type.contains("end") || type.contains("summary")) return "outro";
        if (type.contains("concept") || type.contains("title")) return "concept_title";
        // Position-based fallback
        if (idx == 0) return "interview_hook";
        if (idx == total - 1) return "outro";
        if (idx == total - 2) return "save_cta";
        return "info_steps";
    }

    private JsonNode normalizeParams(JsonNode params) {
        return normalizeParams(params, null);
    }

    private JsonNode normalizeParams(JsonNode params, String sceneType) {
        if (params == null || !params.isObject()) return params;
        ObjectNode p = (ObjectNode) params;

        // steps: ["text"] → [{"text":"text"}]
        if (p.has("steps") && p.get("steps").isArray()) {
            ArrayNode fixed = json.createArrayNode();
            for (JsonNode s : p.get("steps")) {
                if (s.isTextual()) { ObjectNode n = json.createObjectNode(); n.put("text", s.asText()); fixed.add(n); }
                else fixed.add(s);
            }
            p.set("steps", fixed);
        }

        // stations: ["label"] → [{"label":"label"}]
        if (p.has("stations") && p.get("stations").isArray()) {
            ArrayNode fixed = json.createArrayNode();
            for (JsonNode s : p.get("stations")) {
                if (s.isTextual()) { ObjectNode n = json.createObjectNode(); n.put("label", s.asText()); fixed.add(n); }
                else fixed.add(s);
            }
            p.set("stations", fixed);
        }

        // Per-type: strip fields the render worker doesn't accept
        if ("outro".equals(sceneType)) {
            p.remove("title"); p.remove("kicker"); p.remove("subtitle");
            // points must be a string array
            if (p.has("points") && p.get("points").isArray()) {
                ArrayNode pts = json.createArrayNode();
                for (JsonNode pt : p.get("points")) pts.add(pt.isTextual() ? pt.asText() : pt.path("text").asText(pt.toString()));
                p.set("points", pts);
            }
        }
        if ("save_cta".equals(sceneType)) {
            p.remove("title"); p.remove("kicker"); p.remove("subtitle"); p.remove("steps");
        }
        if ("interview_hook".equals(sceneType)) {
            p.remove("kicker"); p.remove("subtitle"); p.remove("steps"); p.remove("title");
        }
        if ("concept_title".equals(sceneType)) {
            p.remove("steps"); p.remove("question"); p.remove("answer");
        }
        return p;
    }

    private ObjectNode buildVoiceLine(int sceneIndex, double offset, JsonNode vl) {
        ObjectNode n = json.createObjectNode();
        n.put("scene", sceneIndex);
        n.put("offset", offset);
        n.put("text", vl.path("text").asText(""));
        n.put("caption", vl.path("caption").asText(""));
        return n;
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private JsonNode extractJson(String raw) throws Exception {
        log.debug("Raw LLM response ({} chars): {}", raw.length(),
                raw.substring(0, Math.min(500, raw.length())));

        // Strip markdown code fences if present
        String cleaned = raw.replaceAll("(?s)```json\\s*", "").replaceAll("```\\s*", "").strip();

        int start = cleaned.indexOf('{'), end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            log.warn("No JSON object found. Raw ({} chars): {}", raw.length(),
                    raw.substring(0, Math.min(800, raw.length())));
            throw new IllegalStateException("No JSON object in LLM response");
        }
        try {
            return json.readTree(cleaned.substring(start, end + 1));
        } catch (Exception e) {
            // Try stricter: find the FIRST valid top-level object
            log.warn("JSON parse failed on slice, trying fallback: {}", e.getMessage());
            throw new IllegalStateException("JSON parse failed: " + e.getMessage());
        }
    }

    private String bestReelSummary(Long accountId) {
        if (accountId == null) return "No previous reels.";
        try {
            var pastReels = reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                    accountId, -1L, PageRequest.of(0, 5));
            if (pastReels.isEmpty()) return "No previous reels yet — this is the first.";
            StringBuilder sb = new StringBuilder();
            for (var reel : pastReels) {
                var report = analysisReports.findByReelId(reel.getId()).stream()
                        .max(Comparator.comparingInt(com.creatorcoach.feedback.domain.AnalysisReport::getHours));
                report.ifPresent(r -> {
                    try {
                        JsonNode card = json.readTree(r.getReportJson());
                        int score = card.path("verdict").path("score").asInt(0);
                        String headline = card.path("verdict").path("headline").asText("");
                        sb.append(String.format("Reel %d: score %d — %s%n", reel.getId(), score, headline));
                        // Top fix
                        JsonNode fixes = card.path("fixes");
                        if (fixes.isArray() && fixes.size() > 0)
                            sb.append("  Top issue: ").append(fixes.get(0).path("fix").asText("")).append("\n");
                    } catch (Exception ignored) {}
                });
            }
            return sb.length() > 0 ? sb.toString() : "No analysis reports yet.";
        } catch (Exception e) { return "Could not load previous performance."; }
    }
}
