package com.creatorcoach.web;

import com.creatorcoach.feedback.AnalyzeService;
import com.creatorcoach.feedback.ImprovementService;
import com.creatorcoach.feedback.ImprovementService.ImprovementReport;
import com.creatorcoach.feedback.domain.AnalysisReport;
import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.service.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/reels/{reelId}/analysis")
public class AnalysisController {

    private final AnalyzeService analyzer;
    private final ImprovementService improvements;
    private final AnalysisReportRepository reports;
    private final ObjectMapper json;

    public AnalysisController(AnalyzeService analyzer, ImprovementService improvements,
                              AnalysisReportRepository reports, ObjectMapper json) {
        this.analyzer = analyzer;
        this.improvements = improvements;
        this.reports = reports;
        this.json = json;
    }

    /** List all analysis checkpoints for a reel (24h, 72h, 168h). */
    @GetMapping
    public List<Map<String, Object>> list(@PathVariable Long reelId) {
        return reports.findByReelId(reelId).stream()
                .map(r -> Map.<String, Object>of("id", r.getId(), "hours", r.getHours(), "createdAt", r.getCreatedAt()))
                .toList();
    }

    /** Get the card JSON for a specific checkpoint. */
    @GetMapping("/{hours}")
    public JsonNode get(@PathVariable Long reelId, @PathVariable int hours) throws Exception {
        AnalysisReport r = reports.findByReelIdAndHours(reelId, hours)
                .orElseThrow(() -> new NotFoundException("No " + hours + "h analysis for this reel"));
        return json.readTree(r.getReportJson());
    }

    /** Improvement report: how this reel did vs the previous reel's recommendations. */
    @GetMapping("/improvements")
    public ImprovementReport improvements(@PathVariable Long reelId) {
        return improvements.compare(reelId);
    }

    /**
     * Manually trigger analysis for a checkpoint.
     * ?force=true uses the latest available snapshot regardless of age (testing / catch-up).
     */
    @PostMapping("/{hours}")
    public JsonNode trigger(@PathVariable Long reelId, @PathVariable int hours,
                            @RequestParam(defaultValue = "false") boolean force) throws Exception {
        if (hours != 24 && hours != 72 && hours != 168) {
            throw new IllegalArgumentException("hours must be 24, 72, or 168");
        }
        AnalysisReport r = analyzer.analyze(reelId, hours, force);
        return json.readTree(r.getReportJson());
    }
}
