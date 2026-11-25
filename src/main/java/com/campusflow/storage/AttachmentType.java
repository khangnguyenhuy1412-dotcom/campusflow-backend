package com.campusflow.storage;

/** Kind of file attached to a chat or support message. */
public enum AttachmentType {
    IMAGE("[Hình ảnh]"),
    VIDEO("[Video]");

    /** Shown in previews and notifications when the message has no text. */
    private final String label;

    AttachmentType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
