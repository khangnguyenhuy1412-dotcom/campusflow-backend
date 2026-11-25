package com.campusflow.moderation.entity;

public enum KeywordAction {
    /** The content is refused when it is saved. */
    BLOCK,
    /** The content is saved, and an automatic report is filed for the moderators. */
    FLAG
}
