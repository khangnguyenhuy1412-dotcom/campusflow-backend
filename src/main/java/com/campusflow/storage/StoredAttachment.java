package com.campusflow.storage;

/**
 * A validated file saved by {@link AttachmentProcessor}.
 *
 * @param sha256    SHA-256 (hex) of the file exactly as the user uploaded it, before any re-encoding
 * @param sizeBytes size of the uploaded file
 */
public record StoredAttachment(String url, AttachmentType type, String sha256, long sizeBytes) {
}
