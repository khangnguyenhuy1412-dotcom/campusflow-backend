package com.campusflow.urgent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.support.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** "Cần gấp ở trường": post, answer, pick a helper, expiry, and university boundaries. */
class UrgentRequestIntegrationTest extends IntegrationTest {

    private long postRequest(TestUser user, String content) throws Exception {
        return read(mockMvc.perform(as(user, withJson(post("/api/urgent-requests"), Map.of("content", content, "minutes", 30))))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    @Test
    void studentsOfTheSameUniversityHelpAndOnlyTheChosenHelperSeesTheContact() throws Exception {
        TestUser asker = registerVerifiedUser("Asker");
        TestUser helper = registerVerifiedUser("Helper");
        TestUser other = registerVerifiedUser("Other");
        long spotId = read(mockMvc.perform(as(asker, get("/api/urgent-requests/spots")))).get(0).path("id").asLong();

        long id = read(mockMvc.perform(as(asker, withJson(post("/api/urgent-requests"),
                        Map.of("content", "Cần mượn sạc laptop Dell 65W ngay", "spotId", spotId, "placeNote", "bàn số 12", "minutes", 60))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.place").isNotEmpty())
                .andExpect(jsonPath("$.mine").value(true))).path("id").asLong();

        mockMvc.perform(as(helper, get("/api/urgent-requests")))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].content").value("Cần mượn sạc laptop Dell 65W ngay"));

        mockMvc.perform(as(asker, withJson(post("/api/urgent-requests/{id}/responses", id), Map.of("message", "tự giúp"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(helper, withJson(post("/api/urgent-requests/{id}/responses", id), Map.of("message", "Mình ở tầng 2, mang xuống liền"))))
                .andExpect(status().isCreated());
        mockMvc.perform(as(helper, withJson(post("/api/urgent-requests/{id}/responses", id), Map.of("message", "lần hai"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(other, withJson(post("/api/urgent-requests/{id}/responses", id), Map.of("message", "Mình cũng có"))))
                .andExpect(status().isCreated());
        mockMvc.perform(as(asker, get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("URGENT_RESPONSE"));

        // The requester sees every offer; a helper only their own
        JsonNode mine = read(mockMvc.perform(as(asker, get("/api/urgent-requests/{id}", id))));
        assertThat(mine.path("responses")).hasSize(2);
        mockMvc.perform(as(other, get("/api/urgent-requests/{id}", id))).andExpect(jsonPath("$.responses.length()").value(1));

        long helperResponse = mine.path("responses").get(0).path("id").asLong();
        mockMvc.perform(as(asker, post("/api/urgent-requests/{id}/responses/{r}/choose", id, helperResponse)))
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.contact.fullName").value("Helper"));
        mockMvc.perform(as(helper, get("/api/urgent-requests/{id}", id))).andExpect(jsonPath("$.contact.fullName").value("Asker"));
        mockMvc.perform(as(other, get("/api/urgent-requests/{id}", id))).andExpect(jsonPath("$.contact").doesNotExist());
        // Closed requests leave the board
        mockMvc.perform(as(other, get("/api/urgent-requests"))).andExpect(jsonPath("$[?(@.id == " + id + ")]").isEmpty());
    }

    @Test
    void requestsExpireAndStayInsideTheirUniversity() throws Exception {
        TestUser asker = registerVerifiedUser("Asker");
        TestUser helper = registerVerifiedUser("Helper");
        long id = postRequest(asker, "Cần 1 cây bút chì 2B ở phòng thi C302");

        jdbcTemplate.update("update urgent_requests set expires_at = date_sub(now(), interval 1 minute) where id = ?", id);
        mockMvc.perform(as(helper, get("/api/urgent-requests"))).andExpect(jsonPath("$[?(@.id == " + id + ")]").isEmpty());
        mockMvc.perform(as(helper, withJson(post("/api/urgent-requests/{id}/responses", id), Map.of("message", "Có nè"))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(asker, get("/api/urgent-requests/mine"))).andExpect(jsonPath("$[0].expired").value(true));

        // A student of another university cannot see or answer it
        jdbcTemplate.update("insert into universities (name, short_name, email_domain) values ('Trường khác', 'TK', 'truongkhac-test.edu.vn')");
        Long otherUniversity = jdbcTemplate.queryForObject("select id from universities where email_domain = 'truongkhac-test.edu.vn'", Long.class);
        jdbcTemplate.update("update users set university_id = ? where id = ?", otherUniversity, helper.id());
        long fresh = postRequest(asker, "Cần mượn máy tính Casio fx-580");
        mockMvc.perform(as(helper, get("/api/urgent-requests/{id}", fresh))).andExpect(status().isNotFound());
    }

    @Test
    void limitsAndFiltersApply() throws Exception {
        TestUser asker = registerVerifiedUser("Asker");
        postRequest(asker, "Cần mượn ô che mưa ở cổng chính");
        postRequest(asker, "Cần mượn dây sạc type C");
        mockMvc.perform(as(asker, withJson(post("/api/urgent-requests"), Map.of("content", "Yêu cầu thứ ba"))))
                .andExpect(status().isConflict());

        TestUser seller = registerVerifiedUser("Seller");
        mockMvc.perform(as(seller, withJson(post("/api/urgent-requests"), Map.of("content", "Cần mua cần sa gấp"))))
                .andExpect(status().isBadRequest());
        TestUser unverified = registerUser("New");
        mockMvc.perform(as(unverified, withJson(post("/api/urgent-requests"), Map.of("content", "Cần mượn bút bi"))))
                .andExpect(status().isForbidden());
    }
}
