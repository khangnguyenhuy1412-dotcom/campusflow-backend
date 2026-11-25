package com.campusflow.storage;

/** A validated file saved by {@link AttachmentProcessor}. */
public record StoredAttachment(String url, AttachmentType type) {
}
