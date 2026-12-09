package com.creatorcoach.repo;

import com.creatorcoach.domain.IgAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface IgAccountRepository extends JpaRepository<IgAccount, Long> {

    Optional<IgAccount> findByIgUserId(String igUserId);

    List<IgAccount> findByTokenExpiresAtBefore(Instant before);
}
