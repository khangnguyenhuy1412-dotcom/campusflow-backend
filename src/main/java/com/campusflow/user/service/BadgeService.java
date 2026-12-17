package com.campusflow.user.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.exchange.repository.ExchangeRequestRepository.VerifiedDeal;
import com.campusflow.item.entity.ItemType;
import com.campusflow.payment.repository.PaymentRepository;
import com.campusflow.user.dto.BadgeResponse;
import com.campusflow.user.dto.BadgeResponse.Condition;
import com.campusflow.user.repository.BadgePinRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import com.campusflow.review.repository.ReviewRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


/** Only the display order is stored. Eligibility is recalculated, including for pinned badges. */
@Service
@RequiredArgsConstructor
public class BadgeService {

    private final ReviewRepository reviews;
    private final UserRepository userRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final PaymentRepository payments;
    private final BadgePinRepository pins;

    @Transactional(readOnly = true)
    public List<BadgeResponse> badgesOf(Long userId) {
        return myBadges(userId).stream().filter(BadgeResponse::earned).map(BadgeResponse::publicView).toList();
    }

    @Transactional(readOnly = true)
    public List<BadgeResponse> myBadges(Long userId) {
        return collection(userId, pins.findCodes(userId));
    }

    @Transactional
    public List<BadgeResponse> pinBadges(Long userId, List<String> codes) {
        if (codes.size() > 3 || new HashSet<>(codes).size() != codes.size()) {
            throw ApiException.badRequest("Chỉ được ghim tối đa 3 huy hiệu khác nhau.");
        }
        List<BadgeResponse> badges = collection(userId, codes);
        if (badges.stream().filter(badge -> badge.pinOrder() != null).count() != codes.size()) {
            throw ApiException.badRequest("Bạn chỉ có thể ghim huy hiệu đã đạt.");
        }
        pins.replace(userId, codes);
        return badges;
    }

    private List<BadgeResponse> collection(Long userId, List<String> selected) {
        userRepository.findById(userId).filter(User::isActive)
                .orElseThrow(() -> ApiException.notFound("User not found"));
        List<VerifiedDeal> deals = exchangeRepository.findVerifiedDeals(userId);

        Set<Long> partners = new HashSet<>();
        Set<Long> giftReceivers = new HashSet<>();
        int gifts = 0;
        int books = 0;
        int handedOn = 0;
        for (VerifiedDeal deal : deals) {
            boolean asOwner = deal.getOwnerId().equals(userId);
            partners.add(asOwner ? deal.getRequesterId() : deal.getOwnerId());
            if (asOwner || deal.getOfferedItemId() != null) {
                handedOn++;
            }
            if (asOwner && deal.getItemType() == ItemType.GIVEAWAY) {
                gifts++;
                if ("giao-trinh-sach".equals(deal.getCategorySlug())) {
                    books++;
                }
                giftReceivers.add(deal.getRequesterId());
            }
        }
        var rating = reviews.verifiedRating(userId);
        double stars = rating.getAverage() == null ? 0 : rating.getAverage();
        return List.of(
                badge(selected, "FIRST_DEAL", "Giao dịch đầu tiên", "Hoàn tất giao dịch đầu tiên có xác nhận bàn giao.",
                        new Condition("Giao dịch đã xác minh", deals.size(), 1)),
                badge(selected, "GREEN_SEED", "Mầm xanh", "Trao lại món đồ đầu tiên để người khác dùng tiếp.",
                        new Condition("Món đã trao", handedOn, 1)),
                badge(selected, "GENEROUS_GIVER", "Người cho hào phóng", "Tặng 3 món cho ít nhất 2 người khác nhau.",
                        new Condition("Món đã tặng", gifts, 3),
                        new Condition("Người nhận khác nhau", giftReceivers.size(), 2)),
                badge(selected, "STUDY_SUPPORTER", "Người tiếp sức", "Tặng 5 món thuộc danh mục Giáo trình & Sách học tập.",
                        new Condition("Sách, giáo trình đã tặng", books, 5)),
                badge(selected, "ECO_HERO", "Chiến binh xanh", "Trao lại 10 món đồ để người khác dùng tiếp.",
                        new Condition("Món đã trao", handedOn, 10)),
                badge(selected, "GREEN_AMBASSADOR", "Đại sứ xanh", "Trao lại 30 món đồ để người khác dùng tiếp.",
                        new Condition("Món đã trao", handedOn, 30)),
                badge(selected, "COMMUNITY_CONNECTOR", "Kết nối cộng đồng", "Giao dịch với 10 người khác nhau.",
                        new Condition("Đối tác khác nhau", partners.size(), 10)),
                badge(selected, "TRUSTED_TRADER", "Giao dịch chuẩn", "Hoàn tất 5 giao dịch với ít nhất 3 người và được ít nhất 3 người đánh giá, trung bình từ 4,5 sao.",
                        new Condition("Giao dịch đã xác minh", deals.size(), 5),
                        new Condition("Đối tác khác nhau", partners.size(), 3),
                        new Condition("Người đánh giá khác nhau", rating.getReviewers(), 3),
                        new Condition("Điểm trung bình (sao)", stars, 4.5)),
                badge(selected, "TRUSTED_MEMBER", "Thành viên uy tín", "Nhận 10 đánh giá hợp lệ với điểm trung bình từ 4,8 sao.",
                        new Condition("Đánh giá hợp lệ", rating.getTotal(), 10),
                        new Condition("Điểm trung bình (sao)", stars, 4.8)),
                badge(selected, "SAFE_TRADE", "Giao dịch an tâm", "Hoàn tất 10 giao dịch thanh toán qua web đã giải ngân.",
                        new Condition("Giao dịch đã giải ngân", payments.countVerifiedSettlements(userId), 10)));
    }

    private static BadgeResponse badge(List<String> selected, String code, String name, String description,
            Condition... requirements) {
        List<Condition> conditions = List.of(requirements);
        boolean earned = conditions.stream().allMatch(Condition::met);
        int index = selected.indexOf(code);
        Condition first = conditions.getFirst();
        int target = (int) first.target();
        return new BadgeResponse(code, name, description, earned, Math.min((int) first.value(), target), target,
                earned && index >= 0 ? index + 1 : null, conditions);
    }
}
