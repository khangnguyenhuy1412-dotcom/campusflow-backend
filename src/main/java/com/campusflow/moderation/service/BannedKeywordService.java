package com.campusflow.moderation.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.moderation.dto.BannedKeywordRequest;
import com.campusflow.moderation.dto.BannedKeywordResponse;
import com.campusflow.moderation.entity.BannedKeyword;
import com.campusflow.moderation.repository.BannedKeywordRepository;
import com.campusflow.user.repository.UserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Admins maintain the keyword list; changes take effect immediately on this server. */
@Service
@RequiredArgsConstructor
public class BannedKeywordService {

    private final BannedKeywordRepository keywordRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;
    private final ContentFilter contentFilter;

    @Transactional(readOnly = true)
    public List<BannedKeywordResponse> list() {
        return keywordRepository.findAll(Sort.by("action", "phrase")).stream().map(BannedKeywordResponse::from).toList();
    }

    @Transactional
    public BannedKeywordResponse add(Long adminId, BannedKeywordRequest request) {
        String phrase = request.phrase().strip().replaceAll("\\s+", " ");
        if (ContentFilter.normalise(phrase).length() < 2) {
            throw ApiException.badRequest("The keyword must contain at least two letters or digits");
        }
        if (keywordRepository.existsByPhraseIgnoreCase(phrase)) {
            throw ApiException.conflict("This keyword is already in the list");
        }
        BannedKeyword keyword = keywordRepository.save(BannedKeyword.builder()
                .phrase(phrase)
                .action(request.action())
                .reason(request.reason())
                .createdBy(userRepository.getReferenceById(adminId))
                .build());
        auditService.record(adminId, AuditAction.KEYWORD_ADDED, "KEYWORD", keyword.getId(), phrase + " (" + request.action() + ")");
        reloadAfterCommit();
        return BannedKeywordResponse.from(keyword);
    }

    @Transactional
    public void delete(Long adminId, Long id) {
        BannedKeyword keyword = keywordRepository.findById(id).orElseThrow(() -> ApiException.notFound("Keyword not found"));
        keywordRepository.delete(keyword);
        auditService.record(adminId, AuditAction.KEYWORD_DELETED, "KEYWORD", id, keyword.getPhrase());
        reloadAfterCommit();
    }

    private void reloadAfterCommit() {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                contentFilter.reload();
            }
        });
    }
}
