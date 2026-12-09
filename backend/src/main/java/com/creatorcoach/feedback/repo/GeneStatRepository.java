package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.GeneStat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface GeneStatRepository extends JpaRepository<GeneStat, Long> {
    Optional<GeneStat> findByGeneAndOptionValue(String gene, String optionValue);
}
