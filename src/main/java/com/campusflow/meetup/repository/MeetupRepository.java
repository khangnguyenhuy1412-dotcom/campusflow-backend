package com.campusflow.meetup.repository;

import com.campusflow.meetup.entity.Meetup;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MeetupRepository extends JpaRepository<Meetup, Long> {

    @EntityGraph(attributePaths = "spot")
    Optional<Meetup> findByExchangeRequestId(Long exchangeRequestId);

    /** Confirmed meetups of still-active deals starting before {@code until} that have not been reminded yet. */
    @EntityGraph(attributePaths = {"spot", "exchangeRequest", "exchangeRequest.item", "exchangeRequest.item.owner",
            "exchangeRequest.requester"})
    @Query("""
            select m from Meetup m
            where m.status = com.campusflow.meetup.entity.MeetupStatus.CONFIRMED and m.reminderSent = false
              and m.meetAt > :now and m.meetAt <= :until
              and m.exchangeRequest.status = com.campusflow.exchange.entity.ExchangeStatus.ACCEPTED
            """)
    List<Meetup> findDueForReminder(@Param("now") Instant now, @Param("until") Instant until);
}
