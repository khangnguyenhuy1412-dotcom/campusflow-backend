package com.campusflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.support.IntegrationTest;
import com.campusflow.user.entity.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Phase 2: university from email domain, "Cần tìm" matching, QR meetup confirmation. */
class StudentFeaturesIntegrationTest extends IntegrationTest {

    @Autowired
    private ExchangeService exchangeService;

    private long createItem(TestUser owner, String title, String type, Integer price) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("categoryId", 1, "title", title,
                "description", "Còn mới", "itemType", type, "condition", "LIKE_NEW"));
        if (price != null) {
            body.put("price", price);
        }
        return read(mockMvc.perform(as(owner, withJson(post("/api/items"), body))).andExpect(status().isCreated()))
                .path("id").asLong();
    }

    // ------------------------------------------------------------------ universities

    @Test
    void universityIsDetectedFromTheEmailDomain() throws Exception {
        TestUser student = registerVerifiedUser("Hcmus");

        mockMvc.perform(as(student, get("/api/users/me")))
                .andExpect(jsonPath("$.university").value("Trường Đại học Khoa học Tự nhiên, ĐHQG-HCM"));
        mockMvc.perform(get("/api/universities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.shortName == 'HCMUS')].emailDomain").value("hcmus.edu.vn"));
    }

    @Test
    void sameUniversityFilterAndAdminAddedUniversityLinksExistingStudents() throws Exception {
        String unknownEmail = "nam." + System.nanoTime() + "@student.abcuni.edu.vn";
        mockMvc.perform(withJson(post("/api/auth/register"),
                Map.of("email", unknownEmail, "password", PASSWORD, "fullName", "Nam"))).andExpect(status().isCreated());
        JsonNode login = read(mockMvc.perform(withJson(post("/api/auth/login"),
                Map.of("email", unknownEmail, "password", PASSWORD))));
        TestUser unknown = new TestUser(login.path("user").path("id").asLong(), unknownEmail,
                login.path("accessToken").asString(), login.path("refreshToken").asString());
        mockMvc.perform(as(unknown, get("/api/users/me"))).andExpect(jsonPath("$.university").doesNotExist());
        mockMvc.perform(as(unknown, get("/api/items").param("sameUniversity", "true")))
                .andExpect(status().isBadRequest());

        TestUser admin = withRole(registerVerifiedUser("Admin"), Role.ADMIN);
        mockMvc.perform(as(admin, withJson(post("/api/admin/universities"),
                        Map.of("name", "Trường Đại học ABC", "shortName", "ABC", "emailDomain", "abcuni.edu.vn"))))
                .andExpect(status().isCreated());
        mockMvc.perform(as(unknown, get("/api/users/me"))).andExpect(jsonPath("$.university").value("Trường Đại học ABC"));

        // sameUniversity only shows listings from students of my university
        TestUser hcmusSeller = registerVerifiedUser("HcmusSeller");
        long hcmusItem = createItem(hcmusSeller, "Bàn gấp HCMUS " + System.nanoTime(), "GIVEAWAY", null);
        TestUser hcmusBuyer = registerVerifiedUser("HcmusBuyer");
        JsonNode mine = read(mockMvc.perform(as(hcmusBuyer, get("/api/items")
                .param("sameUniversity", "true").param("size", "50"))));
        assertThat(ids(mine.path("content"))).contains(hcmusItem);
        JsonNode other = read(mockMvc.perform(as(login(unknown), get("/api/items").param("sameUniversity", "true"))));
        assertThat(ids(other.path("content"))).doesNotContain(hcmusItem);
    }

    // ------------------------------------------------------------------ want-list

    @Test
    void wantedPostIsNotifiedWhenAMatchingItemIsListed() throws Exception {
        TestUser seeker = registerVerifiedUser("Seeker");
        TestUser seller = registerVerifiedUser("Seller");
        String unique = "k" + System.nanoTime();

        long postId = read(mockMvc.perform(as(seeker, withJson(post("/api/wanted-posts"), Map.of(
                        "title", "Cần giáo trình Giải tích 1", "keywords", "giai tich 1 " + unique,
                        "maxPrice", 60000, "sameUniversityOnly", false))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))).path("id").asLong();
        mockMvc.perform(get("/api/wanted-posts/{id}", postId)).andExpect(status().isOk());

        // Too expensive and wrong volume: no match
        createItem(seller, "Giải tích 1 " + unique, "SALE", 90000);
        createItem(seller, "Giải tích 2 " + unique, "SALE", 30000);
        // Matches: accent-insensitive keywords, price within budget
        long matchId = createItem(seller, "Giáo trình GIẢI TÍCH 1 " + unique, "SALE", 45000);

        JsonNode notification = awaitNotification(seeker, "WANTED_MATCH");
        assertThat(notification.path("itemId").asLong()).isEqualTo(matchId);
        assertThat(mail.awaitEmail(seeker.email(), "Cần tìm").getText()).contains("GIẢI TÍCH 1");
        Thread.sleep(500);
        assertThat(notificationsOfType(seeker, "WANTED_MATCH")).as("only the matching item is notified").hasSize(1);

        JsonNode matches = read(mockMvc.perform(as(seeker, get("/api/wanted-posts/{id}/matches", postId))));
        assertThat(ids(matches)).containsExactly(matchId);
        mockMvc.perform(as(seller, get("/api/wanted-posts/{id}/matches", postId))).andExpect(status().isNotFound());

        mockMvc.perform(as(seeker, withJson(post("/api/wanted-posts/{id}/close", postId), Map.of("fulfilled", true))))
                .andExpect(jsonPath("$.status").value("FULFILLED"));
    }

    @Test
    void itemsListedBeforeThePostAndInAnotherCategoryStillMatch() throws Exception {
        TestUser seeker = registerVerifiedUser("EarlySeeker");
        TestUser seller = registerVerifiedUser("EarlySeller");
        String unique = "k" + System.nanoTime();
        // Already on the market before the post exists, filed under category 1
        long earlier = createItem(seller, "Bàn phím cơ " + unique, "SALE", 800000);

        // The seeker files the post under another category
        long postId = read(mockMvc.perform(as(seeker, withJson(post("/api/wanted-posts"), Map.of(
                        "title", "Bàn phím cơ", "keywords", "ban phim " + unique, "categoryId", 2,
                        "maxPrice", 1300000, "sameUniversityOnly", false))))
                .andExpect(status().isCreated())).path("id").asLong();

        JsonNode matches = read(mockMvc.perform(as(seeker, get("/api/wanted-posts/{id}/matches", postId))));
        assertThat(ids(matches)).containsExactly(earlier);
    }

    // ------------------------------------------------------------------ two-sided hand-over

    @Test
    void onlyTheReceiverCompletesTheDealAndCanObjectToADeliveryMark() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser receiver = registerVerifiedUser("Receiver");
        long itemId = createItem(giver, "Quạt mini " + System.nanoTime(), "GIVEAWAY", null);
        long requestId = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"),
                Map.of("itemId", itemId))))).path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());

        // Each side has its own button: the giver marks delivered, the receiver confirms
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isForbidden());
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/not-received", requestId))).andExpect(status().isConflict());
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/delivered", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.deliveredAt").isNotEmpty());
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isConflict());
        assertThat(notificationsOfType(receiver, "EXCHANGE_DELIVERED")).as("the receiver is asked to confirm").hasSize(1);
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/received", requestId))).andExpect(status().isForbidden());

        // "Not received" clears the mark and tells the giver
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/not-received", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveredAt").doesNotExist())
                .andExpect(jsonPath("$.receiverObjected").value(true));
        assertThat(notificationsOfType(giver, "EXCHANGE_NOT_RECEIVED")).hasSize(1);

        // They meet again; this time the receiver confirms
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/received", requestId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.receiverConfirmed").value(true));
        mockMvc.perform(get("/api/items/{id}", itemId)).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(notificationsOfType(giver, "EXCHANGE_COMPLETED")).as("the giver is told").hasSize(1);
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/received", requestId))).andExpect(status().isConflict());
    }

    @Test
    void aDeliveryTheReceiverObjectedToNeverCompletesByItself() throws Exception {
        TestUser giver = registerVerifiedUser("Giver");
        TestUser receiver = registerVerifiedUser("Receiver");
        long itemId = createItem(giver, "Đèn bàn " + System.nanoTime(), "GIVEAWAY", null);
        long requestId = read(mockMvc.perform(as(receiver, withJson(post("/api/exchange-requests"),
                Map.of("itemId", itemId))))).path("id").asLong();
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/accept", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(receiver, post("/api/exchange-requests/{id}/not-received", requestId))).andExpect(status().isOk());
        mockMvc.perform(as(giver, post("/api/exchange-requests/{id}/delivered", requestId))).andExpect(status().isOk());

        exchangeService.completeUnanswered(Instant.now().plus(Duration.ofDays(30)));
        mockMvc.perform(as(giver, get("/api/exchange-requests/{id}", requestId)))
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    /** Ids of the top-level objects only (findValues would also return nested category/owner ids). */
    private static List<Long> ids(JsonNode array) {
        return array.valueStream().map(node -> node.path("id").asLong()).toList();
    }

    private List<JsonNode> notificationsOfType(TestUser user, String type) throws Exception {
        JsonNode content = read(mockMvc.perform(as(user, get("/api/notifications").param("size", "50")))).path("content");
        return content.valueStream().filter(n -> type.equals(n.path("type").asString())).toList();
    }

    /** Want-list matching runs in the background after the item is saved, so wait for it. */
    private JsonNode awaitNotification(TestUser user, String type) throws Exception {
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            List<JsonNode> found = notificationsOfType(user, type);
            if (!found.isEmpty()) {
                return found.getFirst();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("No " + type + " notification");
    }
}
