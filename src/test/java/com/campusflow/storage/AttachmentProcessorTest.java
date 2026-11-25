package com.campusflow.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class AttachmentProcessorTest {

    /** Builds the first bytes of an ISO base media file: a box size, "ftyp" and the major brand. */
    private static byte[] ftyp(String brand) {
        byte[] head = new byte[32];
        head[3] = 0x20;
        System.arraycopy("ftyp".getBytes(StandardCharsets.US_ASCII), 0, head, 4, 4);
        System.arraycopy(brand.getBytes(StandardCharsets.US_ASCII), 0, head, 8, 4);
        return head;
    }

    private static byte[] ebml(String docType) {
        byte[] head = new byte[40];
        head[0] = 0x1A;
        head[1] = 0x45;
        head[2] = (byte) 0xDF;
        head[3] = (byte) 0xA3;
        byte[] type = docType.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(type, 0, head, 20, type.length);
        return head;
    }

    @Test
    void recognisesPhoneAndBrowserVideoFormats() {
        assertThat(AttachmentProcessor.videoExtension(ftyp("isom"))).isEqualTo("mp4");
        assertThat(AttachmentProcessor.videoExtension(ftyp("mp42"))).isEqualTo("mp4");
        assertThat(AttachmentProcessor.videoExtension(ftyp("qt  "))).as("iPhone .mov").isEqualTo("mov");
        assertThat(AttachmentProcessor.videoExtension(ebml("webm"))).isEqualTo("webm");
    }

    @Test
    void doesNotTreatPhotosOrOtherFilesAsVideo() {
        assertThat(AttachmentProcessor.videoExtension(ftyp("heic"))).as("HEIC photos share the ftyp box").isNull();
        assertThat(AttachmentProcessor.videoExtension(ebml("matroska"))).as("MKV does not play in browsers").isNull();
        assertThat(AttachmentProcessor.videoExtension("<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)))
                .isNull();
        assertThat(AttachmentProcessor.videoExtension(new byte[3])).isNull();
    }
}
