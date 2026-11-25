package com.campusflow.meetup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.meetup.service.MeetupService;
import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Planning the hand-over: campus spots, propose/confirm, re-proposals and reminders. */
class MeetupIntegrationTest extends IntegrationTest {

    @Autowired
    private MeetupService meetupService;

    private record Deal(TestUser seller, TestUser buyer, long requestId) {
    }

    private Deal acceptedDeal() throws Exception {
        TestUser seller = registerVerifiedUser("Seller");
        TestUser buyer = registerVerifiedUser("Buyer");
        long itemId = read(mockMvc.perform(as(seller, withJson(post("/api/items"), Map.of(
                        "categoryId", 1, "title", "Sách Triết học", "description", "Có ghi chú",
                        "itemType", "GIVEAWAY", "condition", "USED"))))
                .andExpect(status().isCreated())).path("id").asLong();
        long requestId = read(mockMvc.perform(as(buyer, withJson(post("/api/exchange-requests"), Map.of("itemId", itemId)))))
                .path("id").asLong();
        return new Deal(seller, buyer, requestId);
    }

    private static Map<String, Object> at(Object place, Instant when) {
        return place instanceof Long spotId
                ? Map.of("spotId", spotId, "meetAt", when.toString())
                : Map.of("customPlace", place, "meetAt", when.toString());
    }

    @Test
    void sidesProposeAndConfirmAPlaceOnCampus() throws Exception {
        Deal deal = acceptedDeal();
        Instant tomorrow = Instant.now().plus(Duration.ofDays(1));

        // Planning starts only after the request is accepted
        mockMvc.perform(as(deal.buyer(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()), at("Thư viện", tomorrow))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/accept", deal.requestId()))).andExpect(status().isOk());
        mockMvc.perform(as(deal.buyer(), get("/api/exchange-requests/{id}/meetup", deal.requestId()))).andExpect(status().isNoContent());

        // Test students are from HCMUS, which has seeded spots
        JsonNode spots = read(mockMvc.perform(as(deal.buyer(), get("/api/exchange-requests/{id}/meetup-spots", deal.requestId()))));
        assertThat(spots.size()).isGreaterThanOrEqualTo(3);
        long spotId = spots.get(0).path("id").asLong();

        mockMvc.perform(as(deal.buyer(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()), at(spotId, tomorrow))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROPOSED"))
                .andExpect(jsonPath("$.proposedByMe").value(true))
                .andExpect(jsonPath("$.place").value(spots.get(0).path("name").asString()));
        // The proposer cannot confirm their own proposal
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/meetup/confirm", deal.requestId())))
                .andExpect(status().isConflict());
        mockMvc.perform(as(deal.seller(), get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("MEETUP_PROPOSED"));

        // The seller suggests another place instead; now the buyer has to confirm
        mockMvc.perform(as(deal.seller(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()),
                        at("Quán cà phê trước cổng phụ", tomorrow.plus(Duration.ofHours(2))))))
                .andExpect(jsonPath("$.place").value("Quán cà phê trước cổng phụ"))
                .andExpect(jsonPath("$.spot").doesNotExist());
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/meetup/confirm", deal.requestId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    @Test
    void timesMustBeRealisticAndOutsidersSeeNothing() throws Exception {
        Deal deal = acceptedDeal();
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/accept", deal.requestId()))).andExpect(status().isOk());

        mockMvc.perform(as(deal.buyer(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()),
                        at("Cổng", Instant.now().plus(Duration.ofMinutes(5))))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(deal.buyer(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()),
                        at("Cổng", Instant.now().plus(Duration.ofDays(45))))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(as(deal.buyer(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()),
                        Map.of("meetAt", Instant.now().plus(Duration.ofDays(1)).toString()))))
                .andExpect(status().isBadRequest());

        TestUser stranger = registerVerifiedUser("Stranger");
        mockMvc.perform(as(stranger, get("/api/exchange-requests/{id}/meetup", deal.requestId()))).andExpect(status().isNotFound());
    }

    @Test
    void bothSidesAreRemindedOnceBeforeAConfirmedMeeting() throws Exception {
        Deal deal = acceptedDeal();
        mockMvc.perform(as(deal.seller(), post("/api/exchange-requests/{id}/accept", deal.requestId()))).andExpect(status().isOk());
        Instant inFortyMinutes = Instant.now().plus(Duration.ofMinutes(40));
        mockMvc.perform(as(deal.seller(), withJson(put("/api/exchange-requests/{id}/meetup", deal.requestId()), at("Căn-tin khu B", inFortyMinutes))))
                .andExpect(status().isOk());

        // Not confirmed yet: no reminder
        meetupService.sendDueReminders(Instant.now());
        mockMvc.perform(as(deal.buyer(), post("/api/exchange-requests/{id}/meetup/confirm", deal.requestId()))).andExpect(status().isOk());

        assertThat(meetupService.sendDueReminders(Instant.now())).isGreaterThanOrEqualTo(1);
        mockMvc.perform(as(deal.buyer(), get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("MEETUP_REMINDER"));
        mockMvc.perform(as(deal.seller(), get("/api/notifications")))
                .andExpect(jsonPath("$.content[0].type").value("MEETUP_REMINDER"));

        // Only once
        long before = jdbcTemplate.queryForObject("select count(*) from notifications where type = 'MEETUP_REMINDER'", Long.class);
        meetupService.sendDueReminders(Instant.now());
        assertThat(jdbcTemplate.queryForObject("select count(*) from notifications where type = 'MEETUP_REMINDER'", Long.class))
                .isEqualTo(before);
    }

    @Test
    void adminsManageCampusSpots() throws Exception {
        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        long hcmus = jdbcTemplate.queryForObject("select id from universities where email_domain = 'hcmus.edu.vn'", Long.class);
        String name = "Sảnh nhà I " + System.nanoTime();

        long id = read(mockMvc.perform(as(admin, withJson(post("/api/admin/meetup-spots"),
                        Map.of("universityId", hcmus, "name", name, "description", "Có ghế ngồi"))))
                .andExpect(status().isCreated())).path("id").asLong();
        mockMvc.perform(as(admin, withJson(post("/api/admin/meetup-spots"), Map.of("universityId", hcmus, "name", name))))
                .andExpect(status().isConflict());
        mockMvc.perform(as(admin, get("/api/admin/meetup-spots")))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].universityShortName").value("HCMUS"));
        mockMvc.perform(as(admin, delete("/api/admin/meetup-spots/{id}", id))).andExpect(status().isNoContent());
    }
}
