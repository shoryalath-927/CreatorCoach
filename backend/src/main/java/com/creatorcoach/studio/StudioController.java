package com.creatorcoach.studio;

import com.creatorcoach.feedback.CriticService;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.studio.StudioDtos.*;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/** Reel Studio: storyboard → preview → render → voice → download → link to the posted reel. */
@RestController
@RequestMapping("/api/studio")
public class StudioController {

    private final StudioService studio;
    private final WorkerClient worker;
    private final CriticService critic;
    private final ReelGenomeRepository genomes;

    public StudioController(StudioService studio, WorkerClient worker,
                            CriticService critic, ReelGenomeRepository genomes) {
        this.studio = studio;
        this.worker = worker;
        this.critic = critic;
        this.genomes = genomes;
    }

    @GetMapping("/templates")
    public List<TemplateDto> templates() {
        return studio.templates();
    }

    @GetMapping("/projects")
    public List<ProjectSummaryDto> projects(@RequestParam(required = false) Long accountId,
                                            @RequestParam(required = false) Long reelId) {
        return studio.list(accountId, reelId);
    }

    @PostMapping("/projects")
    public ProjectDetailDto create(@Valid @RequestBody CreateProjectRequest req) {
        return studio.create(req);
    }

    @GetMapping("/projects/{id}")
    public ProjectDetailDto get(@PathVariable Long id) {
        return studio.get(id);
    }

    @PatchMapping("/projects/{id}")
    public ProjectDetailDto update(@PathVariable Long id, @Valid @RequestBody UpdateProjectRequest req) {
        return studio.update(id, req);
    }

    @DeleteMapping("/projects/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        studio.delete(id);
        return ResponseEntity.noContent().build();
    }

    /** One frame as PNG. Send `storyboard` to preview unsaved edits. */
    // no `produces` here: errors must still be able to come back as JSON
    @PostMapping("/projects/{id}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable Long id, @Valid @RequestBody PreviewRequest req) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore())
                .body(studio.preview(id, req));
    }

    @PostMapping("/projects/{id}/render")
    public JobDto render(@PathVariable Long id) {
        return studio.render(id);
    }

    @PutMapping("/projects/{id}/voice-lines")
    public List<VoiceLineDto> replaceLines(@PathVariable Long id, @Valid @RequestBody List<@Valid VoiceLineInput> lines) {
        return studio.replaceLines(id, lines);
    }

    /** Use your own recording for one line instead of TTS. */
    @PostMapping(value = "/projects/{id}/voice-lines/{lineId}/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public VoiceLineDto upload(@PathVariable Long id, @PathVariable Long lineId,
                               @RequestParam("file") MultipartFile file) throws IOException {
        return studio.uploadLine(id, lineId, file);
    }

    /** Upload an existing reel/video as the source for scripted voiceover (no storyboard render needed). */
    @PostMapping(value = "/projects/{id}/source-video", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProjectDetailDto uploadSourceVideo(@PathVariable Long id,
                                              @RequestParam("file") MultipartFile file) throws IOException {
        return studio.uploadSourceVideo(id, file);
    }

    @PostMapping("/projects/{id}/voice")
    public JobDto voice(@PathVariable Long id, @Valid @RequestBody(required = false) VoiceRequest req) {
        return studio.voice(id, req);
    }

    /**
     * Critic pass: evaluates the project storyboard before posting.
     * Returns hard violations (block), soft warnings, and predicted scores (Stage 2+).
     */
    @PostMapping("/projects/{id}/critique")
    public CriticService.CritiqueResult critique(@PathVariable Long id) {
        ProjectDetailDto detail = studio.get(id);
        ReelGenome genome = detail.project().linkedReelId() != null
                ? genomes.findByReelId(detail.project().linkedReelId()).orElseGet(ReelGenome::new)
                : new ReelGenome();
        List<com.fasterxml.jackson.databind.JsonNode> voiceLineNodes = detail.lines().stream()
                .map(vl -> new com.fasterxml.jackson.databind.node.TextNode(vl.text() != null ? vl.text() : ""))
                .map(n -> (com.fasterxml.jackson.databind.JsonNode) n)
                .toList();
        return critic.critique(genome, detail.storyboard(), voiceLineNodes);
    }

    @PostMapping("/projects/{id}/link")
    public ProjectDetailDto link(@PathVariable Long id, @Valid @RequestBody LinkRequest req) {
        return studio.link(id, req.reelId());
    }

    @DeleteMapping("/projects/{id}/link")
    public ProjectDetailDto unlink(@PathVariable Long id) {
        return studio.unlink(id);
    }

    @GetMapping("/jobs/{jobId}")
    public JobDto job(@PathVariable Long jobId) {
        return studio.job(jobId);
    }

    /** Streams any worker file by its file ID directly (e.g. source video). */
    @GetMapping("/files/{fileId}")
    public void streamFile(@PathVariable String fileId,
                           @RequestHeader(value = HttpHeaders.RANGE, required = false) String range,
                           HttpServletResponse response) {
        worker.streamFile(fileId, range, null, response);
    }

    /** Streams a job's output. kind: preview | video | final | captions. download=true sets an attachment name. */
    @GetMapping("/jobs/{jobId}/file")
    public void file(@PathVariable Long jobId, @RequestParam(required = false) String kind,
                     @RequestParam(defaultValue = "false") boolean download,
                     @RequestHeader(value = HttpHeaders.RANGE, required = false) String range,
                     HttpServletResponse response) {
        String fileId = studio.fileFor(jobId, kind);
        worker.streamFile(fileId, range, download ? studio.downloadName(jobId) : null, response);
    }
}
