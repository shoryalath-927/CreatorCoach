package com.creatorcoach.web;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.feedback.BriefService;
import com.creatorcoach.feedback.domain.Brief;
import com.creatorcoach.feedback.repo.BriefRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.service.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/feedback")
public class FeedbackController {

    private final BriefService briefService;
    private final BriefRepository briefs;
    private final IgReelRepository reels;
    private final ObjectMapper json;
    private final int configStage;

    public FeedbackController(BriefService briefService, BriefRepository briefs,
                              IgReelRepository reels, ObjectMapper json, AppProperties props) {
        this.briefService = briefService;
        this.briefs = briefs;
        this.reels = reels;
        this.json = json;
        this.configStage = props.feedback() != null ? props.feedback().stage() : 1;
    }

    @GetMapping("/stage")
    public Map<String, Object> stage() {
        long reelCount = reels.count();
        int autoStage = reelCount >= 25 ? 3 : reelCount >= 10 ? 2 : 1;
        int effective = Math.max(configStage, autoStage);
        return Map.of("stage", effective, "configStage", configStage, "reelCount", reelCount,
                "autoStage", autoStage, "note", stageNote(effective));
    }

    /** Generate a next-reel brief for a given account. */
    @PostMapping("/briefs")
    public BriefDto generate(@RequestParam Long accountId,
                             @RequestParam(required = false) String topic) {
        Brief b = briefService.generate(accountId, topic);
        return toDto(b);
    }

    @GetMapping("/briefs")
    public List<BriefDto> list(@RequestParam Long accountId,
                               @RequestParam(defaultValue = "draft") String status) {
        return briefs.findByAccountIdOrderByCreatedAtDesc(accountId).stream()
                .filter(b -> status.equals(b.getStatus()))
                .map(this::toDto).toList();
    }

    @GetMapping("/briefs/{id}")
    public BriefDto get(@PathVariable Long id) {
        return toDto(briefs.findById(id).orElseThrow(() -> new NotFoundException("Brief not found")));
    }

    /** Approve or mark as used. */
    @PatchMapping("/briefs/{id}")
    public BriefDto update(@PathVariable Long id, @RequestBody Map<String, String> body) {
        Brief b = briefs.findById(id).orElseThrow(() -> new NotFoundException("Brief not found"));
        String status = body.get("status");
        if (status != null && List.of("draft","approved","used").contains(status)) b.setStatus(status);
        return toDto(briefs.save(b));
    }

    public record BriefDto(
            Long id, String status, String testingGene, String topic,
            JsonNode genome, JsonNode changed, JsonNode hookOptions,
            String createdAt
    ) {}

    private BriefDto toDto(Brief b) {
        return new BriefDto(b.getId(), b.getStatus(), b.getTestingGene(), b.getTopic(),
                parseJson(b.getGenomeJson()), parseJson(b.getChangedJson()),
                parseJson(b.getHookOptions()), b.getCreatedAt().toString());
    }

    private JsonNode parseJson(String s) {
        if (s == null) return json.nullNode();
        try { return json.readTree(s); } catch (Exception e) { return json.nullNode(); }
    }

    private String stageNote(int stage) {
        return switch (stage) {
            case 1 -> "Manual loop: analysis + rulebook in hypothesis mode. You pick the next reel.";
            case 2 -> "Assisted loop: critic before posting, next-reel brief with one test gene.";
            case 3 -> "Learning loop: Thompson sampling, regression critic, auto-proposed rules.";
            default -> "";
        };
    }
}
