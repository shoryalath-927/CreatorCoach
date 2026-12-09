package com.creatorcoach.studio;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface VoiceLineRepository extends JpaRepository<VoiceLine, Long> {

    List<VoiceLine> findByProjectIdOrderByPositionAsc(Long projectId);
}
