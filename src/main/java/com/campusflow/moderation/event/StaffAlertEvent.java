package com.campusflow.moderation.event;

/**
 * New work for the moderation team (a complaint or a report), pushed live to staff who are online
 * so nothing waits until someone happens to open the admin area.
 * @param kind DISPUTE or REPORT
 */
public record StaffAlertEvent(String kind, Long id, String title) {
}
