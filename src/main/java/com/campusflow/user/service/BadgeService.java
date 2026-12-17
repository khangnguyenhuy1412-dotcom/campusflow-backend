package com.campusflow.user.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.exchange.repository.ExchangeRequestRepository.VerifiedDeal;
import com.campusflow.item.entity.ItemType;
import com.campusflow.user.dto.BadgeResponse;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import com.campusflow.review.repository.ReviewRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reputation badges, computed from the user's deals every time (no stored state to get out of sync).
 * Only deals whose receiver confirmed receipt count (not auto-completed ones), and badges need several different partners,
 * so two friends cannot earn them with fake deals between themselves.
 */
@Service
@RequiredArgsConstructor
public class BadgeService {

    static final int FIRST_DEAL = 1;
    static final int GENEROUS_GIFTS = 3;
    static final int GENEROUS_PARTNERS = 2;
    static final int TRUSTED_DEALS = 5;
    static final int TRUSTED_PARTNERS = 3;
    static final int TRUSTED_REVIEWERS = 3;
    static final double TRUSTED_RATING = 4.5;
    static final int ECO_ITEMS = 10;

    private final ReviewRepository reviews;
    private final UserRepository userRepository;
    private final ExchangeRequestRepository exchangeRepository;

    @Transactional(readOnly = true)
    public List<BadgeResponse> badgesOf(Long userId) {
        userRepository.findById(userId).filter(User::isActive)
                .orElseThrow(() -> ApiException.notFound("User not found"));
        List<VerifiedDeal> deals = exchangeRepository.findVerifiedDeals(userId);

        Set<Long> partners = new HashSet<>();
        Set<Long> giftReceivers = new HashSet<>();
        int gifts = 0;
        int handedOn = 0;
        for (VerifiedDeal deal : deals) {
            boolean asOwner = deal.getOwnerId().equals(userId);
            partners.add(asOwner ? deal.getRequesterId() : deal.getOwnerId());
            if (asOwner || deal.getOfferedItemId() != null) {
                handedOn++;
            }
            if (asOwner && deal.getItemType() == ItemType.GIVEAWAY) {
                gifts++;
                giftReceivers.add(deal.getRequesterId());
            }
        }
        var rating = reviews.verifiedRating(userId);
        boolean goodRating = rating.getReviewers() >= TRUSTED_REVIEWERS
                && rating.getAverage() != null && rating.getAverage() >= TRUSTED_RATING;

        return List.of(
                badge("FIRST_DEAL", "Giao dịch đầu tiên", "Hoàn tất 1 giao dịch được người nhận xác nhận",
                        deals.size(), FIRST_DEAL, true),
                badge("GENEROUS_GIVER", "Người cho hào phóng",
                        "Tặng miễn phí ít nhất " + GENEROUS_GIFTS + " món cho " + GENEROUS_PARTNERS + " người khác nhau trở lên",
                        gifts, GENEROUS_GIFTS, giftReceivers.size() >= GENEROUS_PARTNERS),
                badge("TRUSTED_TRADER", "Giao dịch chuẩn",
                        "Ít nhất " + TRUSTED_DEALS + " giao dịch đã xác minh với " + TRUSTED_PARTNERS + " người khác nhau, đánh giá từ "
                                + TRUSTED_RATING + "★ từ ít nhất " + TRUSTED_REVIEWERS + " người đánh giá qua giao dịch đã xác minh",
                        deals.size(), TRUSTED_DEALS, partners.size() >= TRUSTED_PARTNERS && goodRating),
                badge("ECO_HERO", "Chiến binh xanh", "Trao lại " + ECO_ITEMS + " món đồ cũ cho người khác dùng tiếp",
                        handedOn, ECO_ITEMS, true));
    }

    private static BadgeResponse badge(String code, String name, String description, int count, int target,
            boolean otherConditions) {
        return new BadgeResponse(code, name, description, count >= target && otherConditions, Math.min(count, target), target);
    }
}
