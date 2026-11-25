package com.campusflow.storage;

import com.campusflow.common.exception.ApiException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * Validates and stores one photo or video sent in a chat or support message.
 * <p>
 * Photos go through {@link ImageProcessor} (decoded, resized, metadata such as GPS removed).
 * Videos cannot be re-encoded in Java, so they are recognised by their content signature (never by
 * file name or Content-Type) and only MP4, MOV and WebM are accepted. Videos are only played by the
 * browser's video element, never executed, so a valid container is enough.
 */
@Component
@RequiredArgsConstructor
public class AttachmentProcessor {

    public static final long MAX_VIDEO_BYTES = 20L * 1024 * 1024;
    private static final int MAX_IMAGE_SIDE = 1600;
    /** ISO base media "ftyp" brands of ordinary MP4 / phone videos. */
    private static final Map<String, String> VIDEO_BRANDS = Map.ofEntries(
            Map.entry("isom", "mp4"), Map.entry("iso2", "mp4"), Map.entry("iso4", "mp4"),
            Map.entry("iso5", "mp4"), Map.entry("iso6", "mp4"), Map.entry("mp41", "mp4"),
            Map.entry("mp42", "mp4"), Map.entry("avc1", "mp4"), Map.entry("M4V ", "mp4"),
            Map.entry("dash", "mp4"), Map.entry("3gp4", "mp4"), Map.entry("3gp5", "mp4"),
            Map.entry("3gp6", "mp4"), Map.entry("qt  ", "mov"));
    private static final byte[] EBML_MAGIC = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};

    private final ImageProcessor imageProcessor;
    private final FileStorage fileStorage;
    private final StoredFileCleanup storedFileCleanup;

    /**
     * Stores the file under {@code folder} and removes it again if the surrounding transaction
     * rolls back, so a failed message never leaves an orphan file.
     */
    public StoredAttachment store(String folder, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("Attachment file is empty");
        }
        byte[] head = readHead(file);
        String videoExtension = videoExtension(head);
        StoredAttachment stored;
        if (videoExtension != null) {
            if (file.getSize() > MAX_VIDEO_BYTES) {
                throw ApiException.badRequest("Videos can be at most 20 MB");
            }
            byte[] content = readAll(file);
            stored = new StoredAttachment(fileStorage.store(folder, content, videoExtension), AttachmentType.VIDEO,
                    sha256(content), content.length);
        } else {
            ImageProcessor.ProcessedImage image = imageProcessor.processSingle(file, MAX_IMAGE_SIDE);
            byte[] original = readAll(file);
            stored = new StoredAttachment(fileStorage.store(folder, image.content(), image.extension()), AttachmentType.IMAGE,
                    sha256(original), original.length);
        }
        storedFileCleanup.deleteOnRollback(List.of(stored.url()));
        return stored;
    }

    /** Returns mp4, mov or webm for a supported video, or null when the content is not a video. */
    static String videoExtension(byte[] head) {
        if (head.length >= 12 && "ftyp".equals(new String(head, 4, 4, StandardCharsets.US_ASCII))) {
            return VIDEO_BRANDS.get(new String(head, 8, 4, StandardCharsets.US_ASCII));
        }
        if (head.length >= 4 && head[0] == EBML_MAGIC[0] && head[1] == EBML_MAGIC[1]
                && head[2] == EBML_MAGIC[2] && head[3] == EBML_MAGIC[3]) {
            // Matroska and WebM share the EBML header; browsers only play the WebM flavour reliably
            return new String(head, StandardCharsets.ISO_8859_1).contains("webm") ? "webm" : null;
        }
        return null;
    }

    /** Hex SHA-256: lets anyone check later that an evidence file is byte-for-byte the uploaded one. */
    static String sha256(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private static byte[] readHead(MultipartFile file) {
        try (var input = file.getInputStream()) {
            return input.readNBytes(64);
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the uploaded file");
        }
    }

    private static byte[] readAll(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Could not read the uploaded file");
        }
    }
}
