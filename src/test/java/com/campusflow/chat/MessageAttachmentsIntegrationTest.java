package com.campusflow.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Photos and videos in buyer-seller chat and in support tickets. */
class MessageAttachmentsIntegrationTest extends IntegrationTest {

    private static MockMultipartFile png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(200, 120, BufferedImage.TYPE_INT_RGB), "png", out);
        return new MockMultipartFile("file", "loi.png", "image/png", out.toByteArray());
    }

    /** A tiny file with an MP4 signature; the server never decodes videos, it only checks the container. */
    private static MockMultipartFile mp4() {
        byte[] content = new byte[256];
        content[3] = 0x20;
        System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, content, 4, 8);
        return new MockMultipartFile("file", "giao-nhan.mp4", "video/mp4", content);
    }

    private static MockMultipartHttpServletRequestBuilder upload(TestUser user, String url, long id,
            MockMultipartFile file, String caption) {
        MockMultipartHttpServletRequestBuilder request = multipart(url, id);
        request.file(file);
        if (caption != null) {
            request.param("content", caption);
        }
        request.header("Authorization", "Bearer " + user.accessToken());
        return request;
    }

    private long startConversation(TestUser seller, TestUser buyer) throws Exception {
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 3, "title", "Tai nghe Bluetooth", "description", "Còn mới",
                        "itemType", "SALE", "price", 150000, "condition", "LIKE_NEW"))))
                .andExpect(status().isCreated())).path("id").asLong();
        return read(mockMvc.perform(as(buyer, withJson(post("/api/conversations"), Map.of("itemId", itemId))))
                .andExpect(status().isOk())).path("id").asLong();
    }

    @Test
    void participantsSendPhotosAndVideosInChat() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        TestUser stranger = registerVerifiedUser("Stranger");
        long conversationId = startConversation(seller, buyer);

        JsonNode photo = read(mockMvc.perform(upload(buyer, "/api/conversations/{id}/attachments", conversationId,
                        png(), "Món này còn không bạn?"))
                .andExpect(status().isCreated()));
        assertThat(photo.path("attachmentType").asString()).isEqualTo("IMAGE");
        assertThat(photo.path("attachmentUrl").asString()).startsWith("/uploads/chat/").endsWith(".png");
        assertThat(photo.path("content").asString()).isEqualTo("Món này còn không bạn?");

        JsonNode video = read(mockMvc.perform(upload(seller, "/api/conversations/{id}/attachments", conversationId,
                        mp4(), null))
                .andExpect(status().isCreated()));
        assertThat(video.path("attachmentType").asString()).isEqualTo("VIDEO");
        assertThat(video.path("attachmentUrl").asString()).endsWith(".mp4");
        assertThat(video.path("content").asString()).isEmpty();

        // A video-only message shows a label in the conversation list
        mockMvc.perform(as(buyer, get("/api/conversations/{id}", conversationId)))
                .andExpect(jsonPath("$.lastMessagePreview").value("[Video]"));
        mockMvc.perform(as(buyer, get("/api/conversations/{id}/messages", conversationId)))
                .andExpect(jsonPath("$[0].attachmentType").value("VIDEO"))
                .andExpect(jsonPath("$[1].attachmentType").value("IMAGE"));

        // Outsiders cannot post files into someone else's conversation
        mockMvc.perform(upload(stranger, "/api/conversations/{id}/attachments", conversationId, png(), null))
                .andExpect(status().isNotFound());
    }

    @Test
    void filesThatAreNeitherPhotoNorVideoAreRejected() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long conversationId = startConversation(seller, buyer);

        MockMultipartFile script = new MockMultipartFile("file", "video.mp4", "video/mp4",
                "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(upload(buyer, "/api/conversations/{id}/attachments", conversationId, script, null))
                .andExpect(status().isBadRequest());
        mockMvc.perform(upload(buyer, "/api/conversations/{id}/attachments", conversationId, png(), "x".repeat(2001)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void userAndStaffExchangeEvidenceInSupportTickets() throws Exception {
        TestUser user = registerVerifiedUser("Student");
        TestUser other = registerVerifiedUser("Other");
        TestUser moderator = withRole(registerVerifiedUser("Mod"), Role.MODERATOR);
        long ticketId = read(mockMvc.perform(as(user, withJson(post("/api/support/tickets"),
                        Map.of("subject", "Món đồ bị hỏng", "message", "Mình gửi video làm bằng chứng"))))
                .andExpect(status().isCreated())).path("id").asLong();

        JsonNode evidence = read(mockMvc.perform(upload(user, "/api/support/tickets/{id}/attachments", ticketId,
                        mp4(), null))
                .andExpect(status().isCreated()));
        assertThat(evidence.path("attachmentType").asString()).isEqualTo("VIDEO");
        assertThat(evidence.path("attachmentUrl").asString()).startsWith("/uploads/support/");

        mockMvc.perform(upload(other, "/api/support/tickets/{id}/attachments", ticketId, png(), null))
                .andExpect(status().isNotFound());
        mockMvc.perform(upload(user, "/api/moderation/support-tickets/{id}/attachments", ticketId, png(), null))
                .andExpect(status().isForbidden());

        JsonNode reply = read(mockMvc.perform(upload(moderator, "/api/moderation/support-tickets/{id}/attachments",
                        ticketId, png(), "Hướng dẫn đóng gói"))
                .andExpect(status().isCreated()));
        assertThat(reply.path("fromStaff").asBoolean()).isTrue();

        // The user sees the staff photo without learning which moderator sent it
        mockMvc.perform(as(user, get("/api/support/tickets/{id}/messages", ticketId)))
                .andExpect(jsonPath("$[0].attachmentType").value("IMAGE"))
                .andExpect(jsonPath("$[0].senderName").value("Ban quản trị CampusFlow"))
                .andExpect(jsonPath("$[1].attachmentType").value("VIDEO"));

        mockMvc.perform(as(user, post("/api/support/tickets/{id}/close", ticketId))).andExpect(status().isOk());
        mockMvc.perform(upload(user, "/api/support/tickets/{id}/attachments", ticketId, png(), null))
                .andExpect(status().isConflict());
    }
}
