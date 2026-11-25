package com.campusflow.user.dto;

/**
 * A reputation badge and how close the user is to it.
 *
 * @param code     stable identifier the web app maps to an icon
 * @param progress current count towards {@code target} (capped at the target)
 */
public record BadgeResponse(String code, String name, String description, boolean earned, int progress, int target) {
}
