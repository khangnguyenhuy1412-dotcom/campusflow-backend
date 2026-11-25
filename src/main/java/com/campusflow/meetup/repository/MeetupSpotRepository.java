package com.campusflow.meetup.repository;

import com.campusflow.meetup.entity.MeetupSpot;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MeetupSpotRepository extends JpaRepository<MeetupSpot, Long> {

    @EntityGraph(attributePaths = "university")
    List<MeetupSpot> findByUniversityIdInOrderByUniversityIdAscNameAsc(Collection<Long> universityIds);

    @EntityGraph(attributePaths = "university")
    List<MeetupSpot> findAllByOrderByUniversityIdAscNameAsc();

    boolean existsByUniversityIdAndNameIgnoreCase(Long universityId, String name);
}
