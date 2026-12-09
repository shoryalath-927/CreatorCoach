package com.creatorcoach.studio;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReelProjectRepository extends JpaRepository<ReelProject, Long> {

    List<ReelProject> findAllByOrderByUpdatedAtDesc();

    List<ReelProject> findByAccountIdOrderByUpdatedAtDesc(Long accountId);

    List<ReelProject> findByLinkedReelId(Long reelId);
}
