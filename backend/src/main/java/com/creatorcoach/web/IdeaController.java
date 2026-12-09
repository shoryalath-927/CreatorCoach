package com.creatorcoach.web;

import com.creatorcoach.feedback.IdeaService;
import com.creatorcoach.feedback.IdeaService.Idea;
import com.creatorcoach.feedback.ScriptService;
import com.creatorcoach.feedback.ScriptService.GeneratedScript;
import com.creatorcoach.feedback.ScriptService.ScriptRequest;
import com.creatorcoach.studio.StudioDtos.CreateProjectRequest;
import com.creatorcoach.studio.StudioDtos.ProjectDetailDto;
import com.creatorcoach.studio.StudioDtos.UpdateProjectRequest;
import com.creatorcoach.studio.StudioService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/ideas")
public class IdeaController {

    private final IdeaService ideaService;
    private final ScriptService scriptService;
    private final StudioService studio;
    private final ObjectMapper json;

    public IdeaController(IdeaService ideaService, ScriptService scriptService,
                          StudioService studio, ObjectMapper json) {
        this.ideaService = ideaService;
        this.scriptService = scriptService;
        this.studio = studio;
        this.json = json;
    }

    /** Generate N reel ideas based on creator history. */
    @GetMapping
    public List<Idea> ideas(@RequestParam Long accountId,
                            @RequestParam(defaultValue = "5") int count) {
        return ideaService.generate(accountId, Math.min(count, 10));
    }

    /**
     * Generate a full script from an idea and auto-create a Reel Studio project.
     * Returns the new project so the UI can navigate straight to the editor.
     */
    @PostMapping("/generate-script")
    public ScriptResult generateScript(@RequestBody ScriptRequest req) {
        GeneratedScript script = scriptService.generate(req);

        // Create Reel Studio project with the generated storyboard
        ProjectDetailDto project = studio.create(
                new CreateProjectRequest(script.title(), null, req.accountId()));

        // Update with the generated storyboard
        studio.update(project.project().id(),
                new UpdateProjectRequest(script.title(), script.storyboard(),
                        req.accountId(), null, true, null, null));

        // Add voice lines
        List<com.creatorcoach.studio.StudioDtos.VoiceLineInput> lineInputs = buildVoiceLineInputs(script.voiceLines());
        if (!lineInputs.isEmpty()) {
            studio.replaceLines(project.project().id(), lineInputs);
        }

        // Fetch updated project
        ProjectDetailDto updated = studio.get(project.project().id());
        return new ScriptResult(script.title(), script.topic(), updated);
    }

    public record ScriptResult(String title, String topic, ProjectDetailDto project) {}

    private List<com.creatorcoach.studio.StudioDtos.VoiceLineInput> buildVoiceLineInputs(JsonNode voiceLines) {
        List<com.creatorcoach.studio.StudioDtos.VoiceLineInput> out = new java.util.ArrayList<>();
        int pos = 0;
        for (JsonNode vl : voiceLines) {
            out.add(new com.creatorcoach.studio.StudioDtos.VoiceLineInput(
                    null,
                    vl.path("scene").asInt(),
                    vl.has("offset") ? vl.path("offset").asDouble() : null,
                    null, null,
                    vl.path("text").asText(null),
                    vl.path("caption").asText(null),
                    null));
            pos++;
        }
        return out;
    }
}
