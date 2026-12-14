package com.campusflow.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.campusflow.ai.ClaudeGateway;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

class InsightCacheTest {

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ClaudeGateway> provider = mock(ObjectProvider.class);
    private final ClaudeGateway claude = mock(ClaudeGateway.class);
    private final AiInsightRepository repository = mock(AiInsightRepository.class);
    private final InsightCache cache = new InsightCache(provider, repository, JsonMapper.builder().build());

    @Test
    void reusesTheNoteUntilTheFactsChange() {
        when(provider.getIfAvailable()).thenReturn(claude);
        when(claude.complete(anyString(), anyString(), anyLong())).thenReturn("Rủi ro thấp", "Rủi ro trung bình");
        AtomicReference<AiInsight> stored = new AtomicReference<>();
        when(repository.findByKindAndSubjectId("ITEM_SAFETY", 7L)).thenAnswer(inv -> Optional.ofNullable(stored.get()));
        when(repository.save(any())).thenAnswer(inv -> {
            stored.set(inv.getArgument(0));
            return inv.getArgument(0);
        });

        AiInsightResponse first = cache.note("ITEM_SAFETY", 7L, "prompt", Map.of("price", 100), 500);
        AiInsightResponse again = cache.note("ITEM_SAFETY", 7L, "prompt", Map.of("price", 100), 500);
        AiInsightResponse changed = cache.note("ITEM_SAFETY", 7L, "prompt", Map.of("price", 50), 500);

        assertThat(first.text()).isEqualTo("Rủi ro thấp");
        assertThat(again.text()).isEqualTo("Rủi ro thấp");
        assertThat(changed.text()).isEqualTo("Rủi ro trung bình");
        verify(claude, times(2)).complete(anyString(), anyString(), anyLong());
    }

    @Test
    void withoutAiOnlyTheFactsComeBack() {
        when(provider.getIfAvailable()).thenReturn(null);

        AiInsightResponse response = cache.note("ITEM_SAFETY", 7L, "prompt", Map.of("price", 100), 500);

        assertThat(response.aiAvailable()).isFalse();
        assertThat(response.text()).isNull();
        assertThat(response.facts()).containsEntry("price", 100);
    }
}
