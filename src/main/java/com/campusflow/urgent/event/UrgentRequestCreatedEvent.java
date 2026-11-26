package com.campusflow.urgent.event;

import com.campusflow.urgent.dto.UrgentDtos.UrgentView;

/** Pushed after commit to students of the same university who are online right now. */
public record UrgentRequestCreatedEvent(Long universityId, Long authorId, UrgentView request) {
}
