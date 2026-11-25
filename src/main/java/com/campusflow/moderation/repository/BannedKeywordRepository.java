package com.campusflow.moderation.repository;

import com.campusflow.moderation.entity.BannedKeyword;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BannedKeywordRepository extends JpaRepository<BannedKeyword, Long> {

    boolean existsByPhraseIgnoreCase(String phrase);
}
