package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.Brief;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface BriefRepository extends JpaRepository<Brief, Long> {
    List<Brief> findByStatusOrderByCreatedAtDesc(String status);

    @Query("SELECT b FROM Brief b WHERE b.baseReel.account.id = :accountId ORDER BY b.createdAt DESC")
    List<Brief> findByAccountIdOrderByCreatedAtDesc(@Param("accountId") Long accountId);
}
