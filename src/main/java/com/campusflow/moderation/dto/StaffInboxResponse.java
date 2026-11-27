package com.campusflow.moderation.dto;

/**
 * What is waiting for the moderation team, shown as counters in the admin menu.
 * @param ticketsAwaitingReply open support conversations with user messages no staff member has read
 */
public record StaffInboxResponse(long openReports, long openDisputes, long ticketsAwaitingReply) {
}
