package com.campusflow.dispute.repository;

import com.campusflow.dispute.entity.EvidenceFile;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EvidenceFileRepository extends JpaRepository<EvidenceFile, Long> {

    @EntityGraph(attributePaths = "uploadedBy")
    List<EvidenceFile> findByExchangeRequestIdOrderByIdAsc(Long exchangeRequestId);

    @EntityGraph(attributePaths = "uploadedBy")
    List<EvidenceFile> findByReportIdOrderByIdAsc(Long reportId);

    long countByExchangeRequestIdAndUploadedById(Long exchangeRequestId, Long uploadedById);

    long countByReportId(Long reportId);

    /** Photos or videos one side added to a deal since a moment (e.g. since a return was requested). */
    long countByExchangeRequestIdAndUploadedByIdAndCreatedAtGreaterThanEqual(Long exchangeRequestId, Long uploadedById,
            java.time.Instant since);
}
