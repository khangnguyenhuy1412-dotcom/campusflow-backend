package com.campusflow.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Admin management of categories and of the universities whose email domains may register. */
class CatalogAdminIntegrationTest extends IntegrationTest {

    private static Map<String, Object> category(String name, String slug) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("slug", slug);
        body.put("description", "Mô tả");
        body.put("iconUrl", "dumbbell");
        return body;
    }

    @Test
    void adminManagesCategoriesAndEveryChangeIsAudited() throws Exception {
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        TestUser student = registerVerifiedUser("Student");
        String suffix = Long.toString(System.nanoTime());

        long id = read(mockMvc.perform(as(admin, withJson(post("/api/admin/categories"), category("Thể thao " + suffix, "the-thao-" + suffix))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(get("/api/categories")).andExpect(jsonPath("$[?(@.slug == 'the-thao-" + suffix + "')]").exists());

        // Names and slugs are unique; slugs follow the URL pattern
        mockMvc.perform(as(admin, withJson(post("/api/admin/categories"), category("thể thao " + suffix, "khac-" + suffix))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(admin, withJson(post("/api/admin/categories"), category("Khác " + suffix, "Có Dấu"))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(as(admin, withJson(put("/api/admin/categories/{id}", id), category("Thể thao & dã ngoại " + suffix, "the-thao-" + suffix))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Thể thao & dã ngoại " + suffix));

        // A category with listings cannot be deleted
        long itemId = read(mockMvc.perform(as(student, withJson(post("/api/items"), Map.of(
                        "categoryId", id, "title", "Vợt cầu lông", "description", "Còn tốt",
                        "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(admin, delete("/api/admin/categories/{id}", id))).andExpect(status().isConflict());

        jdbcTemplate.update("update items set category_id = 1 where id = ?", itemId);
        mockMvc.perform(as(admin, delete("/api/admin/categories/{id}", id))).andExpect(status().isNoContent());
        mockMvc.perform(as(admin, delete("/api/admin/categories/{id}", id))).andExpect(status().isNotFound());

        // Students cannot touch the catalog
        mockMvc.perform(as(student, withJson(post("/api/admin/categories"), category("X " + suffix, "x-" + suffix))))
                .andExpect(status().isForbidden());

        mockMvc.perform(as(admin, get("/api/admin/audit-logs")))
                .andExpect(jsonPath("$.content[?(@.action == 'CATEGORY_DELETED')]").exists())
                .andExpect(jsonPath("$.content[?(@.action == 'CATEGORY_UPDATED')]").exists())
                .andExpect(jsonPath("$.content[?(@.action == 'CATEGORY_CREATED')]").exists());
    }

    @Test
    void addingAUniversityLinksStudentsWhoAlreadyRegisteredWithItsDomain() throws Exception {
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        String domain = "dh" + System.nanoTime() + ".edu.vn";
        String email = "sv@student." + domain;
        mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", email, "password", PASSWORD, "fullName", "Tân sinh viên"))))
                .andExpect(status().isCreated());
        assertThat(jdbcTemplate.queryForObject("select university_id from users where email = ?", Long.class, email)).isNull();

        long id = read(mockMvc.perform(as(admin, withJson(post("/api/admin/universities"),
                        Map.of("name", "Đại học Thử nghiệm", "shortName", "DHTN", "emailDomain", domain))))
                .andExpect(status().isCreated())).path("id").asLong();
        // The existing student (on a subdomain) now belongs to the new university
        assertThat(jdbcTemplate.queryForObject("select university_id from users where email = ?", Long.class, email)).isEqualTo(id);

        mockMvc.perform(as(admin, withJson(post("/api/admin/universities"),
                        Map.of("name", "Trùng", "shortName", "T", "emailDomain", domain))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(admin, withJson(put("/api/admin/universities/{id}", id),
                        Map.of("name", "Đại học Thử nghiệm Quốc tế", "shortName", "DHTNQT", "emailDomain", domain))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortName").value("DHTNQT"));
        assertThat(jdbcTemplate.queryForObject("select university from users where email = ?", String.class, email))
                .isEqualTo("Đại học Thử nghiệm Quốc tế");

        mockMvc.perform(as(admin, delete("/api/admin/universities/{id}", id))).andExpect(status().isNoContent());
        // Deleting keeps the student's account but unlinks it
        assertThat(jdbcTemplate.queryForObject("select university_id from users where email = ?", Long.class, email)).isNull();
        mockMvc.perform(get("/api/universities")).andExpect(jsonPath("$[?(@.emailDomain == '" + domain + "')]").doesNotExist());
    }
}
