package com.creatorcoach.manifest;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ReelManifestRepository extends JpaRepository<ReelManifest, Long> {
    List<ReelManifest> findByAccountIdOrderByImportedAtDesc(Long accountId);
    List<ReelManifest> findByAccountIdAndReelIsNullOrderByImportedAtDesc(Long accountId);
    Optional<ReelManifest> findByReelId(Long reelId);
}
