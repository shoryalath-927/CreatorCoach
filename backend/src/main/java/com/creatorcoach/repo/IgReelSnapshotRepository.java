package com.creatorcoach.repo;

import com.creatorcoach.domain.IgReelSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IgReelSnapshotRepository extends JpaRepository<IgReelSnapshot, Long> {

    Optional<IgReelSnapshot> findTopByReelIdOrderByTakenAtDesc(Long reelId);

    List<IgReelSnapshot> findByReelIdOrderByTakenAtAsc(Long reelId);
}
