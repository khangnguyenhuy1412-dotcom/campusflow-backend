package com.campusflow.wanted;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

class WantedPostImagesIntegrationTest extends IntegrationTest {

    private static MockMultipartFile png(String name) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB), "png", out);
        return new MockMultipartFile("files", name, "image/png", out.toByteArray());
    }

    private static MockMultipartHttpServletRequestBuilder upload(TestUser user, long postId, MockMultipartFile... files) {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/wanted-posts/{id}/images", postId);
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        request.header("Authorization", "Bearer " + user.accessToken());
        return request;
    }

    private long createPost(TestUser user) throws Exception {
        return read(mockMvc.perform(as(user, withJson(post("/api/wanted-posts"), Map.of(
                        "title", "Cần giáo trình Kinh tế vi mô", "keywords", "kinh te vi mo",
                        "sameUniversityOnly", false))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void ownerAddsUpToThreePhotosThatEveryoneSees() throws Exception {
        TestUser seeker = registerVerifiedUser("Seeker");
        TestUser other = registerVerifiedUser("Other");
        long postId = createPost(seeker);

        JsonNode uploaded = read(mockMvc.perform(upload(seeker, postId, png("cover.png"), png("back.png")))
                .andExpect(status().isCreated()));
        assertThat(uploaded).hasSize(2);
        assertThat(uploaded.get(0).path("url").asString()).startsWith("/uploads/wanted/");
        assertThat(uploaded.get(0).path("thumbnailUrl").asString()).isNotBlank();

        // Public read and board both carry the photos
        mockMvc.perform(get("/api/wanted-posts/{id}", postId))
                .andExpect(jsonPath("$.images.length()").value(2));

        // Only the owner may add photos, and at most 3 in total
        mockMvc.perform(upload(other, postId, png("x.png")))
                .andExpect(status().isForbidden());
        mockMvc.perform(upload(seeker, postId, png("a.png"), png("b.png")))
                .andExpect(status().isBadRequest());

        long imageId = uploaded.get(0).path("id").asLong();
        mockMvc.perform(as(other, delete("/api/wanted-posts/{id}/images/{imageId}", postId, imageId)))
                .andExpect(status().isForbidden());
        mockMvc.perform(as(seeker, delete("/api/wanted-posts/{id}/images/{imageId}", postId, imageId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void invalidFilesAndClosedPostsAreRejected() throws Exception {
        TestUser seeker = registerVerifiedUser("Seeker");
        long postId = createPost(seeker);

        MockMultipartFile notAnImage = new MockMultipartFile("files", "notes.png", "image/png", "hello".getBytes());
        mockMvc.perform(upload(seeker, postId, notAnImage))
                .andExpect(status().isBadRequest());

        mockMvc.perform(as(seeker, withJson(post("/api/wanted-posts/{id}/close", postId), Map.of("fulfilled", false))))
                .andExpect(status().isOk());
        mockMvc.perform(upload(seeker, postId, png("late.png")))
                .andExpect(status().isConflict());
    }
}
