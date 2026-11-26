package com.campusflow.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.ai.ListingAssistant.Photo;
import com.campusflow.support.IntegrationTest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/**
 * The AI endpoint with the Claude call replaced by a mock: no API key, no network, no cost.
 * Checks what the server does around the model (validation, filtering, photo handling).
 */
class AiSuggestionIntegrationTest extends IntegrationTest {

    @MockitoBean
    private ListingAssistant assistant;

    private static MockMultipartHttpServletRequestBuilder suggest(TestUser user, String title, MockMultipartFile photo) {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/ai/listing-suggestion");
        request.param("title", title);
        if (photo != null) {
            request.file(photo);
        }
        request.header("Authorization", "Bearer " + user.accessToken());
        return request;
    }

    @Test
    void suggestionsAreCheckedBeforeReachingTheStudent() throws Exception {
        TestUser student = registerVerifiedUser("Student");
        String slug = jdbcTemplate.queryForObject("select slug from categories where id = 1", String.class);
        when(assistant.draft(anyString(), anyList(), any()))
                .thenReturn(new ListingDraft(slug, "like_new", "Giáo trình Giải tích 1 - NXB ĐHQG",
                        "Sách còn mới, không ghi chú. Mua năm [năm mua]."));

        mockMvc.perform(get("/api/ai/status").header("Authorization", "Bearer " + student.accessToken()))
                .andExpect(jsonPath("$.enabled").value(true));
        mockMvc.perform(suggest(student, "giao trinh giai tich 1", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryId").value(1))
                .andExpect(jsonPath("$.condition").value("LIKE_NEW"))
                .andExpect(jsonPath("$.title").value("Giáo trình Giải tích 1 - NXB ĐHQG"));

        // Unknown category or condition from the model are dropped instead of trusted
        when(assistant.draft(anyString(), anyList(), any()))
                .thenReturn(new ListingDraft("khong-ton-tai", "brand new", "", "Mô tả"));
        mockMvc.perform(suggest(student, "quạt mini", null))
                .andExpect(jsonPath("$.categoryId").doesNotExist())
                .andExpect(jsonPath("$.condition").doesNotExist())
                .andExpect(jsonPath("$.title").value("quạt mini"));
    }

    @Test
    void prohibitedTitlesNeverLeaveTheServerAndPhotosAreReEncoded() throws Exception {
        TestUser student = registerVerifiedUser("Student");
        mockMvc.perform(suggest(student, "bán ma túy", null)).andExpect(status().isBadRequest());
        verify(assistant, never()).draft(eq("bán ma túy"), anyList(), any());

        when(assistant.draft(anyString(), anyList(), any())).thenReturn(new ListingDraft("", "USED", "Đèn học", "Đèn LED."));
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2400, 1200, BufferedImage.TYPE_INT_RGB), "png", png);
        mockMvc.perform(suggest(student, "đèn học", new MockMultipartFile("photo", "den.png", "image/png", png.toByteArray())))
                .andExpect(status().isOk());
        ArgumentCaptor<Photo> photo = ArgumentCaptor.forClass(Photo.class);
        verify(assistant).draft(eq("đèn học"), anyList(), photo.capture());
        BufferedImage sent = ImageIO.read(new java.io.ByteArrayInputStream(photo.getValue().content()));
        assertThat(Math.max(sent.getWidth(), sent.getHeight())).isLessThanOrEqualTo(1024);
    }

    @Test
    void failuresAndBadInputAreReportedCleanly() throws Exception {
        TestUser student = registerVerifiedUser("Student");
        TestUser unverified = registerUser("New");
        when(assistant.draft(anyString(), anyList(), isNull())).thenThrow(new AiUnavailableException("AI down"));

        mockMvc.perform(suggest(student, "tai nghe", null)).andExpect(status().isServiceUnavailable());
        mockMvc.perform(suggest(student, "ab", null)).andExpect(status().isBadRequest());
        // Same rule as creating a listing: a verified student email is required
        mockMvc.perform(suggest(unverified, "tai nghe", null)).andExpect(status().isForbidden());
    }
}
