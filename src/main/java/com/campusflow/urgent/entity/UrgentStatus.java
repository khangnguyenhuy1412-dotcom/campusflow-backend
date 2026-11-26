package com.campusflow.urgent.entity;

/** OPEN requests stop showing on their own once {@code expiresAt} has passed. */
public enum UrgentStatus {
    OPEN,
    /** The requester picked a helper. */
    RESOLVED,
    CANCELLED
}
