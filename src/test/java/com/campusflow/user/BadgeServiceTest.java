package com.campusflow.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.exchange.repository.ExchangeRequestRepository.VerifiedDeal;
import com.campusflow.item.entity.ItemType;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.review.repository.ReviewRepository;
import com.campusflow.user.dto.BadgeResponse;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.BadgePinRepository;
import com.campusflow.user.repository.UserRepository;
import com.campusflow.user.service.BadgeService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BadgeServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final ExchangeRequestRepository exchanges = mock(ExchangeRequestRepository.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final BadgeService service = new BadgeService(reviews, users, exchanges, payments, mock(BadgePinRepository.class));

    @Test
    void newBadgesUseExactThresholdsAndQualifiedGifts() {
        when(users.findById(1L)).thenReturn(Optional.of(User.builder().build()));
        var rating = mock(ReviewRepository.VerifiedRating.class);
        when(reviews.verifiedRating(1L)).thenReturn(rating);
        when(rating.getAverage()).thenReturn(4.799);
        when(rating.getTotal()).thenReturn(10L);
        when(payments.countVerifiedSettlements(1L)).thenReturn(9L);
        List<VerifiedDeal> deals = new ArrayList<>();
        for (int i = 0; i < 29; i++) {
            deals.add(gift(2L + i % 9, i < 4 ? "giao-trinh-sach" : "thiet-bi-dien-tu"));
        }
        when(exchanges.findVerifiedDeals(1L)).thenReturn(deals);
        assertThat(service.badgesOf(1L)).extracting(BadgeResponse::code)
                .contains("GREEN_SEED", "ECO_HERO")
                .doesNotContain("STUDY_SUPPORTER", "GREEN_AMBASSADOR", "COMMUNITY_CONNECTOR", "TRUSTED_MEMBER", "SAFE_TRADE");

        when(rating.getAverage()).thenReturn(4.8);
        when(rating.getTotal()).thenReturn(9L);
        assertThat(service.badgesOf(1L)).extracting(BadgeResponse::code).doesNotContain("TRUSTED_MEMBER");

        deals.add(gift(11L, "giao-trinh-sach"));
        when(rating.getTotal()).thenReturn(10L);
        when(payments.countVerifiedSettlements(1L)).thenReturn(10L);
        assertThat(service.badgesOf(1L)).extracting(BadgeResponse::code)
                .contains("STUDY_SUPPORTER", "GREEN_AMBASSADOR", "COMMUNITY_CONNECTOR", "TRUSTED_MEMBER", "SAFE_TRADE");
    }

    private VerifiedDeal gift(long receiver, String category) {
        var deal = mock(VerifiedDeal.class);
        when(deal.getOwnerId()).thenReturn(1L);
        when(deal.getRequesterId()).thenReturn(receiver);
        when(deal.getItemType()).thenReturn(ItemType.GIVEAWAY);
        when(deal.getCategorySlug()).thenReturn(category);
        return deal;
    }
}
