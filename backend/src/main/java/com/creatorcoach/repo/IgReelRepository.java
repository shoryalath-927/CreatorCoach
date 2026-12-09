package com.creatorcoach.repo;

import com.creatorcoach.domain.IgReel;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface IgReelRepository extends JpaRepository<IgReel, Long> {

    Optional<IgReel> findByMediaId(String mediaId);

    List<IgReel> findByAccountIdOrderByPostedAtDesc(Long accountId);

    List<IgReel> findByAccountIdAndIdNotOrderByPostedAtDesc(Long accountId, Long excludeId, Pageable page);

    @Query("SELECT r FROM IgReel r WHERE r.account.id = :accountId AND LOWER(r.caption) LIKE LOWER(CONCAT('%', :keyword, '%')) ORDER BY r.postedAt DESC")
    List<IgReel> searchByKeyword(@Param("accountId") Long accountId, @Param("keyword") String keyword);
}
