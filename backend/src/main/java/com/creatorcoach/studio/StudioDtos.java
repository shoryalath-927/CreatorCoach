package com.creatorcoach.studio;

import com.creatorcoach.domain.IgReel;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Reel Studio API shapes. */
public final class StudioDtos {

    private StudioDtos() {}

    public record TemplateDto(String id, String title, String description) {}

    public record ProjectSummaryDto(Long id, String title, ReelProject.Status status, Long accountId,
                                    String accountUsername, Long linkedReelId, double durationSec, int sceneCount,
                                    String templateId, Instant updatedAt) {}

    public record LinkedReelDto(Long id, Long accountId, String caption, String permalink, String thumbnailUrl,
                                Instant postedAt, Double durationSec) {
        static LinkedReelDto of(IgReel r) {
            return r == null ? null : new LinkedReelDto(r.getId(), r.getAccount().getId(), r.getCaption(),
                    r.getPermalink(), r.getThumbnailUrl(), r.getPostedAt(), r.getDurationSec());
        }
    }

    public record JobDto(Long id, RenderJob.Type type, RenderJob.Status status, int progress, String error,
                         JsonNode warnings, JsonNode result, Instant createdAt, Instant finishedAt) {}

    public record VoiceLineDto(Long id, int position, Integer sceneIndex, Double offsetSec, Double startSec,
                               Double endSec, String text, String caption, VoiceLine.Source source,
                               String uploadName, Double uploadDurationSec) {
        static VoiceLineDto of(VoiceLine l) {
            return new VoiceLineDto(l.getId(), l.getPosition(), l.getSceneIndex(), l.getOffsetSec(), l.getStartSec(),
                    l.getEndSec(), l.getText(), l.getCaption(), l.getSource(), l.getUploadName(),
                    l.getUploadDurationSec());
        }
    }

    public record ProjectDetailDto(ProjectSummaryDto project, JsonNode storyboard, List<VoiceLineDto> lines,
                                   JobDto latestRender, JobDto latestVoice, boolean renderStale,
                                   boolean captionsEnabled, String voiceSpeaker, Double voicePace,
                                   LinkedReelDto linkedReel,
                                   String sourceVideoFileId, Double sourceVideoDurationSec) {}

    public record CreateProjectRequest(@Size(max = 200) String title, @Size(max = 32) String templateId,
                                       Long accountId) {}

    public record UpdateProjectRequest(@Size(max = 200) String title, JsonNode storyboard, Long accountId,
                                       Boolean clearAccount, Boolean captionsEnabled,
                                       @Size(max = 32) String voiceSpeaker,
                                       @DecimalMin("0.5") @DecimalMax("2.0") Double voicePace) {}

    public record PreviewRequest(@Min(0) int scene, @DecimalMin("0") double t, JsonNode storyboard) {}

    public record VoiceLineInput(Long id, @Min(0) Integer sceneIndex, Double offsetSec, Double startSec,
                                 Double endSec, @Size(max = 500) String text, @Size(max = 500) String caption,
                                 VoiceLine.Source source) {}

    public record VoiceRequest(Boolean captions, @Size(max = 32) String speaker,
                               @DecimalMin("0.5") @DecimalMax("2.0") Double pace) {}

    public record LinkRequest(@NotNull Long reelId) {}
}
