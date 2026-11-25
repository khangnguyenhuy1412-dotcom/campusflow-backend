package com.campusflow.meetup.entity;

public enum MeetupStatus {
    /** One side suggested a place and time; waiting for the other side. */
    PROPOSED,
    /** Both agreed; a reminder is sent before the meeting. */
    CONFIRMED
}
