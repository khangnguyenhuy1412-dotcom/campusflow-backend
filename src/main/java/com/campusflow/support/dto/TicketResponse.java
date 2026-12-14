package com.campusflow.support.dto;

import com.campusflow.support.entity.DealProblemReason;
import com.campusflow.support.entity.SupportTicket;
import com.campusflow.support.entity.TicketStatus;
import com.campusflow.user.dto.UserSummaryResponse;
import java.time.Instant;

/** @param user the user the ticket is with (useful for staff; for the user it is themselves) */
public record TicketResponse(
        Long id,
        String subject,
        TicketStatus status,
        boolean openedByStaff,
        Long relatedReportId,
        Long relatedDisputeId,
        /** The deal a reported problem is about; staff open it to see the deal and its payments. */
        Long relatedExchangeId,
        DealProblemReason category,
        UserSummaryResponse user,
        long unreadCount,
        Instant lastMessageAt,
        Instant createdAt,
        Instant closedAt) {

    public static TicketResponse from(SupportTicket ticket, long unreadCount) {
        return new TicketResponse(
                ticket.getId(),
                ticket.getSubject(),
                ticket.getStatus(),
                ticket.isOpenedByStaff(),
                ticket.getRelatedReport() == null ? null : ticket.getRelatedReport().getId(),
                ticket.getRelatedDispute() == null ? null : ticket.getRelatedDispute().getId(),
                ticket.getRelatedExchange() == null ? null : ticket.getRelatedExchange().getId(),
                ticket.getCategory(),
                UserSummaryResponse.from(ticket.getUser()),
                unreadCount,
                ticket.getLastMessageAt(),
                ticket.getCreatedAt(),
                ticket.getClosedAt());
    }
}
