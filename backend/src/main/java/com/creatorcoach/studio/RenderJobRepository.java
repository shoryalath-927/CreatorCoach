package com.creatorcoach.studio;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RenderJobRepository extends JpaRepository<RenderJob, Long> {

    Optional<RenderJob> findTopByProjectIdAndTypeOrderByCreatedAtDesc(Long projectId, RenderJob.Type type);

    Optional<RenderJob> findTopByProjectIdAndTypeAndStatusOrderByCreatedAtDesc(Long projectId, RenderJob.Type type,
                                                                               RenderJob.Status status);

    List<RenderJob> findByStatusIn(Collection<RenderJob.Status> statuses);

    List<RenderJob> findByProjectId(Long projectId);
}
