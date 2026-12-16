package com.campusflow.trust.repository;

import com.campusflow.trust.entity.StaffNote;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StaffNoteRepository extends JpaRepository<StaffNote, Long> {

    @EntityGraph(attributePaths = "author")
    List<StaffNote> findByUserIdOrderByIdDesc(Long userId);
}
