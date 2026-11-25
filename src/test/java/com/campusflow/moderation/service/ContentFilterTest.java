package com.campusflow.moderation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.campusflow.common.exception.ApiException;
import com.campusflow.moderation.entity.BannedKeyword;
import com.campusflow.moderation.entity.KeywordAction;
import com.campusflow.moderation.entity.ReportReason;
import com.campusflow.moderation.repository.BannedKeywordRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ContentFilterTest {

    private ContentFilter filter;

    private static BannedKeyword keyword(String phrase, KeywordAction action) {
        return BannedKeyword.builder().phrase(phrase).action(action).reason(ReportReason.SCAM).build();
    }

    @BeforeEach
    void setUp() {
        BannedKeywordRepository repository = mock(BannedKeywordRepository.class);
        when(repository.findAll()).thenReturn(List.of(
                keyword("ma túy", KeywordAction.BLOCK),
                keyword("lồn", KeywordAction.BLOCK),
                keyword("chuyển khoản trước", KeywordAction.FLAG),
                keyword("zalo", KeywordAction.FLAG)));
        filter = new ContentFilter(repository);
    }

    @Test
    void cleanTextPasses() {
        assertThat(filter.screen("Giáo trình Giải tích 1, còn mới 90%", null, "")).isEqualTo(ContentFilter.Screening.CLEAN);
    }

    @Test
    void blockedWordsAreRefusedAndNamed() {
        assertThatThrownBy(() -> filter.screen("Bán MA TÚY giá rẻ"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("ma túy");
    }

    @Test
    void multiWordPhrasesMatchWithoutAccentsAndThroughSeparators() {
        assertThatThrownBy(() -> filter.screen("ban ma tuy")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> filter.screen("m.a t.ú.y")).isInstanceOf(ApiException.class);
        assertThat(filter.screen("Vui lòng chuyen-khoan truoc nhé").phrases()).isEqualTo("chuyển khoản trước");
    }

    @Test
    void shortWordsOnlyMatchWithTheirAccentsAndAsWholeWords() {
        // Without accents this word collides with "lon" (a can), which must not be blocked
        assertThat(filter.screen("Bán 2 lon nước ngọt, quạt Lon-gi").isFlagged()).isFalse();
        // Part of a longer word does not count
        assertThat(filter.screen("zalopay").isFlagged()).isFalse();
        assertThat(filter.screen("liên hệ Zalo 0901").isFlagged()).isTrue();
    }

    @Test
    void flaggedWordsAreAllReported() {
        ContentFilter.Screening screening = filter.screen("Chuyển khoản trước", "rồi nhắn zalo");
        assertThat(screening.flagged()).extracting(ContentFilter.Match::phrase)
                .containsExactlyInAnyOrder("chuyển khoản trước", "zalo");
    }
}
