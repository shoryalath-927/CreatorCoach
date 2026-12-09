package com.creatorcoach.repo;

import com.creatorcoach.domain.IgFollowerHour;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface IgFollowerHourRepository extends JpaRepository<IgFollowerHour, Long> {

    Optional<IgFollowerHour> findByAccountIdAndDayDateAndHourOfDay(Long accountId, LocalDate dayDate, int hourOfDay);

    List<IgFollowerHour> findByAccountIdAndDayDateGreaterThanEqual(Long accountId, LocalDate from);
}
