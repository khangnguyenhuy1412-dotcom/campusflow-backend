package com.campusflow.trust.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.trust.dto.StaffNoteResponse;
import com.campusflow.trust.entity.StaffNote;
import com.campusflow.trust.repository.StaffNoteRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Internal notes staff keep about a user; never shown to the user, never a sanction on their own. */
@Service
@RequiredArgsConstructor
public class StaffNoteService {

    private final StaffNoteRepository noteRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<StaffNoteResponse> notesAbout(Long userId) {
        return noteRepository.findByUserIdOrderByIdDesc(userId).stream().map(StaffNoteResponse::from).toList();
    }

    /** Staff do not keep notes about themselves (they could hide or soften their own record). */
    @Transactional
    public StaffNoteResponse add(Long staffId, Long userId, String content) {
        if (staffId.equals(userId)) {
            throw ApiException.forbidden("You cannot write notes about yourself");
        }
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        StaffNote note = noteRepository.save(StaffNote.builder()
                .user(user).author(userRepository.getReferenceById(staffId)).content(content.strip()).build());
        auditService.record(staffId, AuditAction.STAFF_NOTE_ADDED, "USER", userId, null);
        return StaffNoteResponse.from(noteRepository.findById(note.getId()).orElse(note));
    }
}
