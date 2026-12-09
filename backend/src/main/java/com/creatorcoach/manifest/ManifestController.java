package com.creatorcoach.manifest;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.service.NotFoundException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * Section 1 — POST /api/manifests  (multipart, one or more .reel.json files)
 *             GET  /api/manifests?accountId=…
 *             GET  /api/manifests/unmatched?accountId=…
 *             PATCH /api/manifests/{id}/link  {"reelId": 42}
 */
@RestController
@RequestMapping("/api/manifests")
public class ManifestController {

    public record ManifestDto(Long id, Long accountId, Long reelId, String title, String topic,
                              Double durationSec, String coverKind, String ctaKeyword,
                              String matchMethod, String importedAt, String linkedAt) {
        static ManifestDto of(ReelManifest m) {
            return new ManifestDto(m.getId(),
                    m.getAccount().getId(),
                    m.getReel() == null ? null : m.getReel().getId(),
                    m.getTitle(), m.getTopic(), m.getDurationSec(), m.getCoverKind(),
                    m.getCtaKeyword(), m.getMatchMethod(),
                    m.getImportedAt().toString(),
                    m.getLinkedAt() == null ? null : m.getLinkedAt().toString());
        }
    }

    private final ManifestService service;
    private final ReelManifestRepository repo;
    private final IgAccountRepository accounts;

    public ManifestController(ManifestService service, ReelManifestRepository repo,
                              IgAccountRepository accounts) {
        this.service = service;
        this.repo = repo;
        this.accounts = accounts;
    }

    /** Import one or more .reel.json files. */
    @PostMapping(consumes = "multipart/form-data")
    public ManifestService.ImportResult upload(
            @RequestParam Long accountId,
            @RequestParam("files") List<MultipartFile> files) throws Exception {
        IgAccount acc = accounts.findById(accountId)
                .orElseThrow(() -> new NotFoundException("Account not found"));
        List<byte[]> bytes = files.stream().map(f -> { try { return f.getBytes(); } catch (Exception e) { throw new RuntimeException(e); } }).toList();
        return service.importAll(acc, bytes);
    }

    @GetMapping
    public List<ManifestDto> list(@RequestParam Long accountId) {
        return repo.findByAccountIdOrderByImportedAtDesc(accountId)
                .stream().map(ManifestDto::of).toList();
    }

    @GetMapping("/unmatched")
    public List<ManifestDto> unmatched(@RequestParam Long accountId) {
        return repo.findByAccountIdAndReelIsNullOrderByImportedAtDesc(accountId)
                .stream().map(ManifestDto::of).toList();
    }

    @PatchMapping("/{id}/link")
    public ManifestDto link(@PathVariable Long id, @RequestBody Map<String, Long> body) {
        Long reelId = body.get("reelId");
        if (reelId == null) throw new IllegalArgumentException("reelId required");
        return ManifestDto.of(service.linkManual(id, reelId));
    }
}
