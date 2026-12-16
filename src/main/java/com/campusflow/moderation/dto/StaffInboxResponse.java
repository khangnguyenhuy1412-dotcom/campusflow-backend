package com.campusflow.moderation.dto;

/**
 * What is waiting for the moderation team, shown as counters in the admin menu.
 * @param ticketsAwaitingReply open support conversations with user messages no staff member has read
 * @param openReturnDisputes   returns the seller disputed, waiting for a staff decision
 */
public record StaffInboxResponse(long openReports, long openDisputes, long ticketsAwaitingReply, long openReturnDisputes) {
}
