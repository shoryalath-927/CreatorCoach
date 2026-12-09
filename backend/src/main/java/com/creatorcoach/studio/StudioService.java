package com.creatorcoach.studio;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.service.NotFoundException;
import com.creatorcoach.studio.StudioDtos.*;
import com.creatorcoach.studio.WorkerClient.WorkerJob;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

@Service
public class StudioService {

    private static final Logger log = LoggerFactory.getLogger(StudioService.class);
    private static final List<RenderJob.Status> ACTIVE = List.of(RenderJob.Status.QUEUED, RenderJob.Status.RUNNING);

    private final ReelProjectRepository projects;
    private final RenderJobRepository jobs;
    private final VoiceLineRepository lines;
    private final IgAccountRepository accounts;
    private final IgReelRepository reels;
    private final WorkerClient worker;
    private final StudioProperties props;
    private final ObjectMapper json;

    public StudioService(ReelProjectRepository projects, RenderJobRepository jobs, VoiceLineRepository lines,
                         IgAccountRepository accounts, IgReelRepository reels, WorkerClient worker,
                         StudioProperties props, ObjectMapper json) {
        this.projects = projects;
        this.jobs = jobs;
        this.lines = lines;
        this.accounts = accounts;
        this.reels = reels;
        this.worker = worker;
        this.props = props;
        this.json = json;
    }

    // ------------------------------------------------------------ templates & projects

    public List<TemplateDto> templates() {
        List<TemplateDto> out = new ArrayList<>();
        worker.templates().forEach(t -> out.add(new TemplateDto(t.path("id").asText(), t.path("title").asText(),
                t.path("description").asText(null))));
        return out;
    }

    @Transactional(readOnly = true)
    public List<ProjectSummaryDto> list(Long accountId, Long reelId) {
        List<ReelProject> list = reelId != null ? projects.findByLinkedReelId(reelId)
                : accountId != null ? projects.findByAccountIdOrderByUpdatedAtDesc(accountId)
                : projects.findAllByOrderByUpdatedAtDesc();
        return list.stream().map(this::summary).toList();
    }

    @Transactional
    public ProjectDetailDto create(CreateProjectRequest req) {
        ReelProject p = new ReelProject();
        JsonNode storyboard;
        JsonNode voiceLines = null;
        if (req.templateId() != null && !req.templateId().isBlank()) {
            JsonNode tpl = null;
            for (JsonNode t : worker.templates()) {
                if (req.templateId().equals(t.path("id").asText())) tpl = t;
            }
            if (tpl == null) throw new IllegalArgumentException("Unknown template " + req.templateId());
            storyboard = tpl.get("storyboard");
            voiceLines = tpl.get("voice_lines");
            p.setTemplateId(req.templateId());
            p.setTitle(blankTo(req.title(), tpl.path("title").asText("Untitled reel")));
        } else {
            storyboard = blankStoryboard(blankTo(req.title(), "Untitled reel"));
            p.setTitle(blankTo(req.title(), "Untitled reel"));
        }
        worker.validate(storyboard);
        p.setStoryboardJson(write(storyboard));
        p.setVoiceSpeaker(props.defaultSpeaker());
        if (req.accountId() != null) p.setAccount(account(req.accountId()));
        projects.save(p);
        if (voiceLines != null) {
            int pos = 0;
            for (JsonNode v : voiceLines) {
                VoiceLine l = new VoiceLine();
                l.setProject(p);
                l.setPosition(pos++);
                l.setSceneIndex(v.hasNonNull("scene") ? v.get("scene").asInt() : null);
                l.setOffsetSec(v.hasNonNull("offset") ? v.get("offset").asDouble() : null);
                l.setStartSec(v.hasNonNull("start") ? v.get("start").asDouble() : null);
                l.setEndSec(v.hasNonNull("end") ? v.get("end").asDouble() : null);
                l.setText(v.path("text").asText(null));
                l.setCaption(v.path("caption").asText(null));
                lines.save(l);
            }
        }
        return detail(p);
    }

    @Transactional
    public ProjectDetailDto get(Long id) {
        ReelProject p = project(id);
        // keep in-flight jobs fresh for the page that is polling
        jobs.findTopByProjectIdAndTypeOrderByCreatedAtDesc(id, RenderJob.Type.RENDER).ifPresent(this::refresh);
        jobs.findTopByProjectIdAndTypeOrderByCreatedAtDesc(id, RenderJob.Type.VOICE).ifPresent(this::refresh);
        return detail(p);
    }

    @Transactional
    public ProjectDetailDto update(Long id, UpdateProjectRequest req) {
        ReelProject p = project(id);
        if (req.title() != null && !req.title().isBlank()) p.setTitle(req.title().trim());
        if (req.storyboard() != null) {
            worker.validate(req.storyboard());
            String next = write(req.storyboard());
            if (!next.equals(p.getStoryboardJson())) {
                p.setStoryboardJson(next);
                if (p.getStatus() != ReelProject.Status.POSTED) p.setStatus(ReelProject.Status.DRAFT);
            }
        }
        if (Boolean.TRUE.equals(req.clearAccount())) p.setAccount(null);
        else if (req.accountId() != null) p.setAccount(account(req.accountId()));
        if (req.captionsEnabled() != null) p.setCaptionsEnabled(req.captionsEnabled());
        if (req.voiceSpeaker() != null && !req.voiceSpeaker().isBlank()) p.setVoiceSpeaker(req.voiceSpeaker().trim());
        if (req.voicePace() != null) p.setVoicePace(req.voicePace());
        return detail(p);
    }

    @Transactional
    public void delete(Long id) {
        ReelProject p = project(id);
        List<RenderJob> all = jobs.findByProjectId(id);
        all.forEach(j -> j.setParentJob(null));
        jobs.flush();
        jobs.deleteAll(all);
        lines.deleteAll(lines.findByProjectIdOrderByPositionAsc(id));
        projects.delete(p);
    }

    public byte[] preview(Long id, PreviewRequest req) {
        JsonNode sb = req.storyboard() != null ? req.storyboard() : read(project(id).getStoryboardJson());
        return worker.preview(sb, req.scene(), req.t());
    }

    // ------------------------------------------------------------ render + voice

    @Transactional
    public JobDto render(Long id) {
        ReelProject p = project(id);
        jobs.findTopByProjectIdAndTypeOrderByCreatedAtDesc(id, RenderJob.Type.RENDER)
                .filter(j -> ACTIVE.contains(j.getStatus()))
                .ifPresent(j -> {
                    throw new IllegalStateException("A render is already running for this reel");
                });
        WorkerJob wj = worker.render(read(p.getStoryboardJson()));
        RenderJob j = new RenderJob();
        j.setProject(p);
        j.setType(RenderJob.Type.RENDER);
        j.setWorkerJobId(wj.id());
        j.setStoryboardSha(sha(p.getStoryboardJson()));
        jobs.save(j);
        if (p.getStatus() != ReelProject.Status.POSTED) p.setStatus(ReelProject.Status.RENDERING);
        return dto(j);
    }

    @Transactional
    public List<VoiceLineDto> replaceLines(Long id, List<VoiceLineInput> input) {
        ReelProject p = project(id);
        Map<Long, VoiceLine> existing = new HashMap<>();
        lines.findByProjectIdOrderByPositionAsc(id).forEach(l -> existing.put(l.getId(), l));
        List<VoiceLine> keep = new ArrayList<>();
        int pos = 0;
        for (VoiceLineInput in : input) {
            if (in.sceneIndex() == null && in.startSec() == null) {
                throw new IllegalArgumentException("Line " + (pos + 1) + ": choose a scene or a start time");
            }
            VoiceLine l = in.id() != null && existing.containsKey(in.id()) ? existing.remove(in.id()) : new VoiceLine();
            l.setProject(p);
            l.setPosition(pos++);
            l.setSceneIndex(in.sceneIndex());
            l.setOffsetSec(in.offsetSec());
            l.setStartSec(in.startSec());
            l.setEndSec(in.endSec());
            l.setText(trimToNull(in.text()));
            l.setCaption(trimToNull(in.caption()));
            if (in.source() == VoiceLine.Source.TTS || l.getUploadFileId() == null) {
                l.setSource(VoiceLine.Source.TTS);
                l.setUploadFileId(null);
                l.setUploadName(null);
                l.setUploadDurationSec(null);
            }
            keep.add(l);
        }
        lines.deleteAll(existing.values());
        return lines.saveAll(keep).stream().map(VoiceLineDto::of).toList();
    }

    @Transactional
    public VoiceLineDto uploadLine(Long projectId, Long lineId, MultipartFile file) throws IOException {
        VoiceLine l = lines.findById(lineId)
                .filter(x -> x.getProject().getId().equals(projectId))
                .orElseThrow(() -> new NotFoundException("Voice line not found"));
        if (file.isEmpty()) throw new IllegalArgumentException("The uploaded file is empty");
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse("clip.wav");
        WorkerClient.Upload up = worker.upload(file.getBytes(), name);
        l.setSource(VoiceLine.Source.UPLOAD);
        l.setUploadFileId(up.fileId());
        l.setUploadName(name.length() > 200 ? name.substring(0, 200) : name);
        l.setUploadDurationSec(up.duration());
        return VoiceLineDto.of(l);
    }

    @Transactional
    public ProjectDetailDto uploadSourceVideo(Long id, MultipartFile file) throws IOException {
        ReelProject p = project(id);
        if (file.isEmpty()) throw new IllegalArgumentException("The uploaded file is empty");
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse("video.mp4");
        WorkerClient.Upload up = worker.uploadVideo(file.getBytes(), name);
        p.setSourceVideoFileId(up.fileId());
        p.setSourceVideoDurationSec(up.duration());
        p.setCaptionsEnabled(false); // uploaded videos usually have burnt-in captions
        // Auto-distribute existing lines evenly across video duration
        List<VoiceLine> existing = lines.findByProjectIdOrderByPositionAsc(id);
        if (!existing.isEmpty()) autoDistributeLines(existing, up.duration());
        return detail(p);
    }

    private void autoDistributeLines(List<VoiceLine> ls, double totalSec) {
        int n = ls.size();
        double slotSize = totalSec / n;
        for (int i = 0; i < n; i++) {
            VoiceLine l = ls.get(i);
            l.setSceneIndex(null);
            l.setOffsetSec(null);
            l.setStartSec(Math.round(i * slotSize * 100.0) / 100.0);
            l.setEndSec(Math.round((i + 1) * slotSize * 100.0) / 100.0);
        }
        lines.saveAll(ls);
    }

    @Transactional
    public JobDto voice(Long id, VoiceRequest req) {
        ReelProject p = project(id);
        if (req != null) {
            if (req.captions() != null) p.setCaptionsEnabled(req.captions());
            if (req.speaker() != null && !req.speaker().isBlank()) p.setVoiceSpeaker(req.speaker().trim());
            if (req.pace() != null) p.setVoicePace(req.pace());
        }
        List<VoiceLine> list = lines.findByProjectIdOrderByPositionAsc(id);
        if (list.isEmpty()) throw new IllegalArgumentException("Add at least one voice line");
        List<Map<String, Object>> payload = buildLinePayload(list);
        Map<String, Object> voiceOpts = new HashMap<>();
        voiceOpts.put("speaker", Optional.ofNullable(p.getVoiceSpeaker()).orElse(props.defaultSpeaker()));
        if (p.getVoicePace() != null) voiceOpts.put("pace", p.getVoicePace());

        WorkerJob wj;
        RenderJob parentJob = null;
        if (p.getSourceVideoFileId() != null) {
            // Source video mode: validate lines fit inside the video
            double videoDur = p.getSourceVideoDurationSec() != null ? p.getSourceVideoDurationSec() : Double.MAX_VALUE;
            List<String> overflows = new ArrayList<>();
            for (int idx = 0; idx < payload.size(); idx++) {
                Object endObj = payload.get(idx).get("end");
                if (endObj instanceof Number n && ((Number) n).doubleValue() > videoDur + 0.5) {
                    overflows.add("line " + (idx + 1) + " ends at " + ((Number) n).doubleValue()
                            + "s (video is " + videoDur + "s)");
                }
            }
            if (!overflows.isEmpty()) {
                throw new IllegalArgumentException(
                        "Voice line(s) exceed the video duration — shorten or retiming them: "
                        + String.join("; ", overflows));
            }
            wj = worker.voiceOnFile(p.getSourceVideoFileId(), p.getSourceVideoDurationSec(), payload, voiceOpts, p.isCaptionsEnabled());
        } else {
            // Storyboard mode: requires a finished render
            RenderJob render = jobs.findTopByProjectIdAndTypeAndStatusOrderByCreatedAtDesc(id, RenderJob.Type.RENDER,
                            RenderJob.Status.DONE)
                    .orElseThrow(() -> new IllegalStateException("Render the video first, then add voice"));
            if (!sha(p.getStoryboardJson()).equals(render.getStoryboardSha())) {
                throw new IllegalStateException("The storyboard changed after the last render. Render again, then add voice.");
            }
            wj = worker.voice(render.getWorkerJobId(), payload, voiceOpts, p.isCaptionsEnabled());
            parentJob = render;
        }

        RenderJob j = new RenderJob();
        j.setProject(p);
        j.setType(RenderJob.Type.VOICE);
        j.setWorkerJobId(wj.id());
        j.setParentJob(parentJob);
        j.setStoryboardSha(parentJob != null ? parentJob.getStoryboardSha() : sha(p.getStoryboardJson()));
        jobs.save(j);
        if (p.getStatus() != ReelProject.Status.POSTED) p.setStatus(ReelProject.Status.VOICING);
        return dto(j);
    }

    private List<Map<String, Object>> buildLinePayload(List<VoiceLine> list) {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (VoiceLine l : list) {
            boolean hasAudio = l.getSource() == VoiceLine.Source.UPLOAD && l.getUploadFileId() != null;
            boolean hasText = l.getText() != null && !l.getText().isBlank();
            if (!hasAudio && !hasText) continue; // skip empty lines silently
            Map<String, Object> m = new HashMap<>();
            m.put("id", l.getId());
            m.put("text", l.getText());
            m.put("caption", l.getCaption());
            m.put("scene", l.getSceneIndex());
            m.put("offset", l.getOffsetSec());
            m.put("start", l.getStartSec());
            m.put("end", l.getEndSec());
            if (hasAudio) m.put("audio_file", l.getUploadFileId());
            payload.add(m);
        }
        if (payload.isEmpty()) throw new IllegalArgumentException("Add text to at least one voice line before generating voice");
        return payload;
    }

    @Transactional
    public JobDto job(Long jobId) {
        RenderJob j = jobs.findById(jobId).orElseThrow(() -> new NotFoundException("Job not found"));
        refresh(j);
        return dto(j);
    }

    /** Worker file id for a finished job. kind: preview|video (RENDER) or final (VOICE). */
    @Transactional(readOnly = true)
    public String fileFor(Long jobId, String kind) {
        RenderJob j = jobs.findById(jobId).orElseThrow(() -> new NotFoundException("Job not found"));
        if (j.getStatus() != RenderJob.Status.DONE) throw new IllegalStateException("This job has not finished");
        JsonNode r = read(j.getResultJson());
        String key = switch (kind == null ? "" : kind) {
            case "video" -> "video_file";
            case "final" -> "final_file";
            case "captions" -> "captions_file";
            default -> j.getType() == RenderJob.Type.VOICE ? "final_file" : "preview_file";
        };
        String id = r.path(key).asText(null);
        if (id == null) throw new IllegalArgumentException("This job has no '" + kind + "' file");
        return id;
    }

    @Transactional(readOnly = true)
    public String downloadName(Long jobId) {
        RenderJob j = jobs.findById(jobId).orElseThrow(() -> new NotFoundException("Job not found"));
        String base = j.getProject().getTitle().replaceAll("[^A-Za-z0-9 _-]", "").trim().replace(' ', '-');
        return (base.isEmpty() ? "reel" : base) + (j.getType() == RenderJob.Type.VOICE ? "" : "-novoice") + ".mp4";
    }

    // ------------------------------------------------------------ link to the posted reel

    @Transactional
    public ProjectDetailDto link(Long id, Long reelId) {
        ReelProject p = project(id);
        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));
        p.setLinkedReel(reel);
        p.setAccount(reel.getAccount());
        p.setStatus(ReelProject.Status.POSTED);
        if (reel.getDurationSec() == null) {
            // we know the exact length; this unlocks watch-completion % in the coach
            reel.setDurationSec((double) Math.round(totalDuration(read(p.getStoryboardJson()))));
        }
        return detail(p);
    }

    @Transactional
    public ProjectDetailDto unlink(Long id) {
        ReelProject p = project(id);
        p.setLinkedReel(null);
        boolean voiced = jobs.findTopByProjectIdAndTypeAndStatusOrderByCreatedAtDesc(id, RenderJob.Type.VOICE,
                RenderJob.Status.DONE).isPresent();
        p.setStatus(voiced ? ReelProject.Status.READY : ReelProject.Status.DRAFT);
        return detail(p);
    }

    // ------------------------------------------------------------ job sync

    /** Picks up job progress even when nobody has the page open. */
    @Scheduled(fixedDelay = 4000)
    @Transactional
    public void pollActiveJobs() {
        for (RenderJob j : jobs.findByStatusIn(ACTIVE)) {
            try {
                refresh(j);
            } catch (RuntimeException e) {
                log.debug("Job {} refresh failed: {}", j.getId(), e.getMessage());
            }
        }
    }

    private void refresh(RenderJob j) {
        if (j.getStatus().terminal()) return;
        WorkerJob wj;
        try {
            wj = worker.job(j.getWorkerJobId());
        } catch (IllegalArgumentException notFound) {
            j.setStatus(RenderJob.Status.FAILED);
            j.setError("The render worker lost this job (was its data folder cleared?). Start it again.");
            j.setFinishedAt(Instant.now());
            onFinished(j);
            return;
        }
        j.setProgress(wj.progress() == null ? 0 : wj.progress());
        switch (wj.status()) {
            case "running" -> j.setStatus(RenderJob.Status.RUNNING);
            case "done" -> {
                j.setStatus(RenderJob.Status.DONE);
                j.setResultJson(write(wj.result()));
                j.setWarningsJson(write(wj.warnings()));
                j.setOutputPath(wj.result().path(j.getType() == RenderJob.Type.VOICE ? "final_file" : "preview_file")
                        .asText(null));
                j.setFinishedAt(Instant.now());
                onFinished(j);
            }
            case "failed" -> {
                j.setStatus(RenderJob.Status.FAILED);
                j.setError(wj.error());
                j.setFinishedAt(Instant.now());
                onFinished(j);
            }
            default -> j.setStatus(RenderJob.Status.QUEUED);
        }
    }

    private void onFinished(RenderJob j) {
        ReelProject p = j.getProject();
        boolean latest = jobs.findTopByProjectIdAndTypeOrderByCreatedAtDesc(p.getId(), j.getType())
                .map(x -> x.getId().equals(j.getId())).orElse(false);
        if (!latest || p.getStatus() == ReelProject.Status.POSTED) return;
        if (j.getStatus() == RenderJob.Status.FAILED) p.setStatus(ReelProject.Status.FAILED);
        else p.setStatus(j.getType() == RenderJob.Type.VOICE ? ReelProject.Status.READY : ReelProject.Status.RENDERED);
    }

    // ------------------------------------------------------------ mapping helpers

    private ProjectDetailDto detail(ReelProject p) {
        JsonNode sb = read(p.getStoryboardJson());
        RenderJob render = jobs.findTopByProjectIdAndTypeOrderByCreatedAtDesc(p.getId(), RenderJob.Type.RENDER).orElse(null);
        RenderJob voice = jobs.findTopByProjectIdAndTypeOrderByCreatedAtDesc(p.getId(), RenderJob.Type.VOICE).orElse(null);
        boolean stale = render != null && !sha(p.getStoryboardJson()).equals(render.getStoryboardSha());
        return new ProjectDetailDto(summary(p), sb,
                lines.findByProjectIdOrderByPositionAsc(p.getId()).stream().map(VoiceLineDto::of).toList(),
                render == null ? null : dto(render), voice == null ? null : dto(voice), stale,
                p.isCaptionsEnabled(), p.getVoiceSpeaker(), p.getVoicePace(), LinkedReelDto.of(p.getLinkedReel()),
                p.getSourceVideoFileId(), p.getSourceVideoDurationSec());
    }

    private ProjectSummaryDto summary(ReelProject p) {
        JsonNode sb = read(p.getStoryboardJson());
        IgAccount a = p.getAccount();
        return new ProjectSummaryDto(p.getId(), p.getTitle(), p.getStatus(), a == null ? null : a.getId(),
                a == null ? null : a.getUsername(), p.getLinkedReel() == null ? null : p.getLinkedReel().getId(),
                totalDuration(sb), sb.path("scenes").size(), p.getTemplateId(), p.getUpdatedAt());
    }

    private JobDto dto(RenderJob j) {
        return new JobDto(j.getId(), j.getType(), j.getStatus(), j.getProgress(), j.getError(),
                j.getWarningsJson() == null ? json.createArrayNode() : read(j.getWarningsJson()),
                j.getResultJson() == null ? null : read(j.getResultJson()), j.getCreatedAt(), j.getFinishedAt());
    }

    private static double totalDuration(JsonNode sb) {
        double total = 0;
        for (JsonNode s : sb.path("scenes")) total += s.path("duration").asDouble();
        return total;
    }

    private JsonNode blankStoryboard(String title) {
        Map<String, Object> scene = Map.of("type", "concept_title", "duration", 4,
                "params", Map.of("kicker", "CONCEPT", "title", title));
        return json.valueToTree(Map.of("title", title, "scenes", List.of(scene)));
    }

    private ReelProject project(Long id) {
        return projects.findById(id).orElseThrow(() -> new NotFoundException("Project not found"));
    }

    private IgAccount account(Long id) {
        return accounts.findById(id).orElseThrow(() -> new NotFoundException("Account not found"));
    }

    private String write(JsonNode n) {
        try {
            return json.writeValueAsString(n);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Could not serialise JSON", e);
        }
    }

    private JsonNode read(String s) {
        try {
            return json.readTree(s);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored JSON is corrupt", e);
        }
    }

    private static String sha(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String blankTo(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s.trim();
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
