package com.campusflow.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.campusflow.support.IntegrationTest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class ProfileIntegrationTest extends IntegrationTest {

    @Test
    void bioAndCoverBelongToTheSignedInUserOnly() throws Exception {
        TestUser student = registerVerifiedUser("Student");
        mockMvc.perform(withJson(put("/api/users/me/bio"), Map.of("bio", "Test"))).andExpect(status().isUnauthorized());
        mockMvc.perform(as(student, withJson(put("/api/users/me/bio"), Map.of("bio", "a".repeat(161)))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(student, withJson(put("/api/users/me/bio"), Map.of("bio", "  Mê sách  "))))
                .andExpect(status().isNoContent());
        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(300, 160, BufferedImage.TYPE_INT_RGB), "png", image);
        var file = new MockMultipartFile("file", "photo.png", "image/png", image.toByteArray());
        mockMvc.perform(multipart("/api/users/me/avatar").file(file).header("Authorization", "Bearer " + student.accessToken())).andExpect(status().isOk());
        mockMvc.perform(multipart("/api/users/me/cover").file(file).header("Authorization", "Bearer " + student.accessToken())).andExpect(status().isNoContent());
        var profile = read(mockMvc.perform(get("/api/users/{id}", student.id()))
                .andExpect(jsonPath("$.email").doesNotExist()).andExpect(jsonPath("$.bio").value("Mê sách")));
        assertThat(profile.path("coverUrl").asString()).contains("covers/");
        assertThat(profile.path("avatarUrl").asString()).contains("avatars/");
        mockMvc.perform(as(student, delete("/api/users/me/cover"))).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/users/{id}", student.id())).andExpect(jsonPath("$.coverUrl").doesNotExist())
                .andExpect(jsonPath("$.avatarUrl").value(profile.path("avatarUrl").asString()));
    }

    @Test
    void directMessagesAreSymmetricSeparateAndPrivate() throws Exception {
        TestUser a = registerVerifiedUser("First");
        TestUser b = registerVerifiedUser("Second");
        TestUser other = registerVerifiedUser("Other");
        String direct = "/api/conversations/direct/{id}";
        mockMvc.perform(as(a, post(direct, a.id()))).andExpect(status().isBadRequest());
        mockMvc.perform(as(registerUser("Unverified"), post(direct, a.id()))).andExpect(status().isForbidden());
        mockMvc.perform(as(a, post(direct, withRole(registerVerifiedUser("Admin"), "ROLE_ADMIN").id())))
                .andExpect(status().isNotFound());
        long id = read(mockMvc.perform(as(a, post(direct, b.id()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.item").doesNotExist())).path("id").asLong();
        mockMvc.perform(as(b, get("/api/conversations"))).andExpect(jsonPath("$.totalElements").value(0));
        String messages = "/api/conversations/{id}/messages";
        mockMvc.perform(as(a, withJson(post(messages, id), Map.of("content", "Xin chào"))))
                .andExpect(status().isCreated());
        mockMvc.perform(as(b, post(direct, a.id()))).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.counterpart.id").value(a.id())).andExpect(jsonPath("$.unreadCount").value(1));
        mockMvc.perform(as(other, get(messages, id))).andExpect(status().isNotFound());
        mockMvc.perform(as(b, post("/api/blocks/{id}", a.id()))).andExpect(status().isNoContent());
        mockMvc.perform(as(a, post(direct, b.id()))).andExpect(status().isForbidden());
        mockMvc.perform(as(b, withJson(post(messages, id), Map.of("content", "Test")))).andExpect(status().isForbidden());
    }
}
