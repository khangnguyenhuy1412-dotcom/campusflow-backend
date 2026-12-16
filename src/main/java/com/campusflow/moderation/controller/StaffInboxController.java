package com.campusflow.moderation.controller;

import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.moderation.dto.StaffInboxResponse;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.support.repository.SupportTicketRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Access to /api/moderation/** is limited to ROLE_MODERATOR and ROLE_ADMIN in SecurityConfig. */
@Tag(name = "Moderation")
@RestController
@RequiredArgsConstructor
public class StaffInboxController {

    private final ReportRepository reportRepository;
    private final DisputeRepository disputeRepository;
    private final SupportTicketRepository ticketRepository;
    private final ExchangeRequestRepository exchangeRepository;

    @Operation(summary = "Counters of work waiting for staff: open reports, open complaints, unanswered support messages")
    @GetMapping("/api/moderation/inbox")
    @Transactional(readOnly = true)
    public StaffInboxResponse inbox() {
        return new StaffInboxResponse(
                reportRepository.countByStatus(ReportStatus.OPEN),
                disputeRepository.countByStatus(DisputeStatus.OPEN),
                ticketRepository.countAwaitingStaff(),
                exchangeRepository.countByStatusAndReturnDisputedAtIsNotNull(ExchangeStatus.ACCEPTED));
    }
}
