package com.campusflow.insight;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiInsightRepository extends JpaRepository<AiInsight, Long> {

    Optional<AiInsight> findByKindAndSubjectId(String kind, Long subjectId);
}
