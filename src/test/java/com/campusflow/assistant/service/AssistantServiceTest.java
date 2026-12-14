package com.campusflow.assistant.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.campusflow.item.dto.ItemSummaryResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AssistantServiceTest {

    private static ItemSummaryResponse item(long id) {
        return new ItemSummaryResponse(id, "Item " + id, null, null, null, null, null, false, null, null, null, null);
    }

    @Test
    void cardsFollowTheListingsTheAnswerMentionsInOrder() {
        Map<Long, ItemSummaryResponse> found = new LinkedHashMap<>();
        found.put(1L, item(1));
        found.put(2L, item(2));
        found.put(3L, item(3));

        assertThat(AssistantService.mentioned("Có #3 rẻ hơn #1, còn #3 thì gần trường", found))
                .extracting(ItemSummaryResponse::id).containsExactly(3L, 1L);
    }

    @Test
    void listingsTheToolsNeverReturnedAreIgnored() {
        Map<Long, ItemSummaryResponse> found = Map.of(1L, item(1));

        assertThat(AssistantService.mentioned("Xem #99 nhé", found)).isEmpty();
    }
}
