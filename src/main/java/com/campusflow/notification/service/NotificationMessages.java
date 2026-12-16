package com.campusflow.notification.service;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.event.PaymentEvent;
import java.util.Optional;
import com.campusflow.comment.entity.ItemComment;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.item.entity.Item;
import com.campusflow.moderation.entity.Report;
import com.campusflow.moderation.entity.ReportStatus;
import com.campusflow.review.entity.Review;
import com.campusflow.support.entity.SupportTicket;
import com.campusflow.notification.entity.NotificationType;
import com.campusflow.review.entity.Review;
import com.campusflow.user.entity.User;
import com.campusflow.wanted.entity.WantedPost;
import java.util.ArrayList;
import java.util.List;

/**
 * Decides who is notified about an event and writes the (Vietnamese) text.
 * Kept separate from storage so the wording can be changed and tested on its own.
 */
public final class NotificationMessages {

    private static final int MAX_ITEM_TITLE = 60;

    private NotificationMessages() {
    }

    public static NotificationDraft forExchange(ExchangeEvent event) {
        ExchangeRequest request = event.request();
        Item item = request.getItem();
        User owner = request.getOwner();
        User requester = request.getRequester();
        String itemTitle = quote(item.getTitle());

        return switch (event.type()) {
            case REQUESTED -> new NotificationDraft(owner, NotificationType.EXCHANGE_REQUESTED,
                    "Yêu cầu mới cho " + itemTitle,
                    requester.getFullName() + " " + requestVerb(item) + " " + itemTitle + ".",
                    requester, item, request);
            case ACCEPTED -> request.isRequester(event.actorId())
                    // The buyer accepted the seller's counter-offer
                    ? new NotificationDraft(owner, NotificationType.EXCHANGE_ACCEPTED,
                            "Người mua đồng ý giá của bạn",
                            requester.getFullName() + " đồng ý mua " + itemTitle + " với giá " + vnd(request.getAgreedPrice())
                                    + ". Mở giao dịch để hẹn gặp.",
                            requester, item, request)
                    : new NotificationDraft(requester, NotificationType.EXCHANGE_ACCEPTED,
                            "Yêu cầu đã được chấp nhận",
                            owner.getFullName() + " đã chấp nhận yêu cầu cho " + itemTitle
                                    + (request.getOfferPrice() != null ? " với giá " + vnd(request.getAgreedPrice()) : "")
                                    + ". Mở yêu cầu để xem thông tin liên hệ và hẹn gặp.",
                            owner, item, request);
            case COUNTER_OFFERED -> {
                boolean byOwner = request.isOwner(event.actorId());
                User actor = byOwner ? owner : requester;
                yield new NotificationDraft(byOwner ? requester : owner, NotificationType.PRICE_COUNTER_OFFER,
                        "Trả giá mới cho " + itemTitle,
                        actor.getFullName() + " đề nghị giá " + vnd(request.getOfferPrice()) + ". Mở giao dịch để đồng ý hoặc trả giá lại.",
                        actor, item, request);
            }
            case REJECTED -> new NotificationDraft(requester, NotificationType.EXCHANGE_REJECTED,
                    "Yêu cầu bị từ chối",
                    owner.getFullName() + " đã từ chối yêu cầu của bạn cho " + itemTitle + ".",
                    owner, item, request);
            case AUTO_REJECTED -> new NotificationDraft(requester, NotificationType.EXCHANGE_REJECTED,
                    "Món đồ đã có người nhận",
                    itemTitle + " đã được trao cho người khác. Hãy thử tìm món tương tự nhé!",
                    null, item, request);
            case CANCELLED -> {
                boolean byRequester = request.isRequester(event.actorId());
                User actor = byRequester ? requester : owner;
                User recipient = byRequester ? owner : requester;
                yield new NotificationDraft(recipient, NotificationType.EXCHANGE_CANCELLED,
                        "Yêu cầu đã bị hủy",
                        actor.getFullName() + " đã hủy giao dịch cho " + itemTitle + ".",
                        actor, item, request);
            }
            case AUTO_CANCELLED -> new NotificationDraft(owner, NotificationType.EXCHANGE_CANCELLED,
                    "Yêu cầu đã tự động hủy",
                    "Yêu cầu của " + requester.getFullName() + " cho " + itemTitle
                            + " đã hủy vì món đồ họ đề nghị đổi không còn nữa.",
                    null, item, request);
            case ITEM_REMOVED -> new NotificationDraft(requester, NotificationType.EXCHANGE_CANCELLED,
                    "Yêu cầu đã bị hủy",
                    itemTitle + " không còn trên CampusFlow nên yêu cầu của bạn đã bị hủy.",
                    null, item, request);
            case DELIVERED -> new NotificationDraft(requester, NotificationType.EXCHANGE_DELIVERED,
                    "Bạn đã nhận được " + itemTitle + " chưa?",
                    owner.getFullName() + " báo đã giao " + itemTitle + ". Kiểm tra đồ rồi chọn \"Nhận hàng\" hoặc"
                            + " \"Trả hàng\". Sau 3 ngày không phản hồi, giao dịch tự hoàn tất (tính là nhận hàng).",
                    owner, item, request);
            case NOT_RECEIVED -> new NotificationDraft(owner, NotificationType.EXCHANGE_NOT_RECEIVED,
                    "Người nhận báo chưa nhận được đồ",
                    requester.getFullName() + " báo chưa nhận được " + itemTitle
                            + ". Hãy nhắn tin để hẹn lại, hoặc liên hệ ban quản trị nếu có tranh chấp.",
                    requester, item, request);
            case COMPLETED -> event.actorId() == null
                    // Completed by the system: the receiver did not answer within the confirmation window
                    ? new NotificationDraft(requester, NotificationType.EXCHANGE_COMPLETED,
                            "Giao dịch đã tự động hoàn tất",
                            "Giao dịch " + itemTitle + " đã tự hoàn tất vì bạn không phản hồi trong "
                                    + (request.isShipping() ? "7" : "3") + " ngày sau khi "
                                    + owner.getFullName() + (request.isShipping() ? " gửi hàng" : " báo đã giao")
                                    + ". Hãy để lại đánh giá cho họ!",
                            owner, item, request)
                    // The receiver confirmed receipt: tell the giver
                    : new NotificationDraft(owner, NotificationType.EXCHANGE_COMPLETED,
                            "Giao dịch hoàn tất",
                            requester.getFullName() + " đã xác nhận nhận được " + itemTitle
                                    + ". Hãy để lại đánh giá cho họ!",
                            requester, item, request);
            case PAYMENT_OVERDUE -> new NotificationDraft(requester, NotificationType.EXCHANGE_CANCELLED,
                    "Giao dịch đã hủy vì quá hạn thanh toán",
                    "Bạn chưa thanh toán " + itemTitle + " trong hạn nên giao dịch đã tự hủy và món đồ mở bán lại."
                            + " Việc này được ghi nhận là 1 lượt bùng.",
                    null, item, request);
            case STALE_REMINDER -> new NotificationDraft(requester, NotificationType.EXCHANGE_STALE,
                    "Giao dịch " + itemTitle + " đang bị bỏ dở",
                    "Đã 1 tuần kể từ khi chốt mà chưa bàn giao. Hãy hẹn gặp với " + owner.getFullName()
                            + ", hoặc báo vấn đề nếu bị bùng. Sau 3 ngày nữa giao dịch sẽ tự hủy.",
                    null, item, request);
            case STALE_CANCELLED -> new NotificationDraft(requester, NotificationType.EXCHANGE_CANCELLED,
                    "Giao dịch đã tự hủy",
                    "Giao dịch " + itemTitle + " đã tự hủy vì không có bàn giao nào sau khi chốt."
                            + " Nếu bạn đã thanh toán online, tiền sẽ được hoàn lại.",
                    null, item, request);
            case SHIPPED -> new NotificationDraft(requester, NotificationType.EXCHANGE_SHIPPED,
                    itemTitle + " đã được gửi đi",
                    owner.getFullName() + " đã gửi hàng qua " + request.getShippingCarrier() + ", mã vận đơn "
                            + request.getTrackingCode() + ". Kiểm tra hàng (nên quay video lúc mở) rồi chọn \"Nhận hàng\" hoặc"
                            + " \"Trả hàng\". Sau 7 ngày không phản hồi, giao dịch tự hoàn tất (tính là nhận hàng).",
                    owner, item, request);
            case SHIP_OVERDUE -> new NotificationDraft(requester, NotificationType.EXCHANGE_CANCELLED,
                    "Giao dịch đã hủy vì người bán chưa gửi hàng",
                    owner.getFullName() + " không gửi " + itemTitle + " đúng hạn nên giao dịch đã tự hủy."
                            + " Tiền bạn đã trả sẽ được hoàn lại; hãy kiểm tra tài khoản nhận tiền trong Cài đặt.",
                    null, item, request);
            case STAFF_CANCELLED -> new NotificationDraft(requester, NotificationType.EXCHANGE_CANCELLED,
                    "Ban quản trị đã hủy giao dịch",
                    "Sau khi xem xét, ban quản trị đã hủy giao dịch " + itemTitle
                            + ". Nếu bạn đã thanh toán online, tiền sẽ được hoàn lại cho bạn.",
                    null, item, request);
            case STAFF_COMPLETED -> new NotificationDraft(owner, NotificationType.EXCHANGE_COMPLETED,
                    "Ban quản trị đã hoàn tất giao dịch",
                    "Sau khi xem xét, ban quản trị đã hoàn tất giao dịch " + itemTitle
                            + ". Nếu người mua đã thanh toán online, tiền sẽ được chuyển cho bạn.",
                    null, item, request);
            case RETURN_REQUESTED -> new NotificationDraft(owner, NotificationType.EXCHANGE_RETURN,
                    requester.getFullName() + " muốn trả lại " + itemTitle,
                    "Lý do: " + request.getReturnReason().label() + ". Người mua tự chịu phí gửi trả. Khi nhận lại đồ,"
                            + " hãy kiểm tra (nên quay video lúc mở) rồi xác nhận để hoàn tiền cho người mua.",
                    requester, item, request);
            case RETURN_SENT -> new NotificationDraft(owner, NotificationType.EXCHANGE_RETURN,
                    requester.getFullName() + " đã gửi trả " + itemTitle,
                    (request.getReturnTrackingCode() == null ? "Người mua báo đã trao lại đồ cho bạn."
                            : "Gửi qua " + request.getReturnCarrier() + ", mã vận đơn " + request.getReturnTrackingCode() + ".")
                            + " Nhận được thì bấm \"Đã nhận lại hàng\"; hàng không đúng thì bấm \"Hàng trả về không đúng\"."
                            + " Sau 7 ngày không phản hồi, người mua sẽ được hoàn tiền.",
                    requester, item, request);
            case RETURN_DISPUTED -> new NotificationDraft(owner, NotificationType.EXCHANGE_RETURN,
                    "Đã gửi báo cáo hàng trả về cho ban quản trị",
                    "Ban quản trị sẽ so bằng chứng của hai bên về " + itemTitle + " rồi quyết định. Tiền vẫn được giữ đến lúc đó.",
                    null, item, request);
            case RETURNED -> new NotificationDraft(requester, NotificationType.EXCHANGE_RETURN,
                    "Trả hàng xong: bạn sẽ được hoàn tiền",
                    (event.actorId() == null
                            ? owner.getFullName() + " không phản hồi trong 7 ngày sau khi bạn gửi trả " + itemTitle + "."
                            : owner.getFullName() + " đã nhận lại " + itemTitle + ".")
                            + " Nếu bạn đã thanh toán online, ban quản trị sẽ hoàn tiền vào tài khoản nhận tiền của bạn.",
                    null, item, request);
        };
    }

    /** Staff decisions concern both sides; the side not covered by {@link #forExchange} is told too. */
    public static Optional<NotificationDraft> forExchangeOtherSide(ExchangeEvent event) {
        ExchangeRequest request = event.request();
        String itemTitle = quote(request.getItem().getTitle());
        return switch (event.type()) {
            case STAFF_CANCELLED -> Optional.of(new NotificationDraft(request.getOwner(),
                    NotificationType.EXCHANGE_CANCELLED, "Ban quản trị đã hủy giao dịch",
                    "Sau khi xem xét báo cáo, ban quản trị đã hủy giao dịch " + itemTitle
                            + " và hoàn tiền cho người mua (nếu đã thanh toán online).",
                    null, request.getItem(), request));
            case STAFF_COMPLETED -> Optional.of(new NotificationDraft(request.getRequester(),
                    NotificationType.EXCHANGE_COMPLETED, "Ban quản trị đã hoàn tất giao dịch",
                    "Sau khi xem xét báo cáo, ban quản trị đã hoàn tất giao dịch " + itemTitle + ".",
                    null, request.getItem(), request));
            case STALE_REMINDER -> Optional.of(new NotificationDraft(request.getOwner(),
                    NotificationType.EXCHANGE_STALE, "Giao dịch " + itemTitle + " đang bị bỏ dở",
                    "Đã 1 tuần kể từ khi chốt mà chưa bàn giao. Hãy hẹn gặp với " + request.getRequester().getFullName()
                            + ", hoặc báo vấn đề nếu bị bùng. Sau 3 ngày nữa giao dịch sẽ tự hủy và món đồ mở bán lại.",
                    null, request.getItem(), request));
            case STALE_CANCELLED -> Optional.of(new NotificationDraft(request.getOwner(),
                    NotificationType.EXCHANGE_CANCELLED, "Giao dịch đã tự hủy",
                    "Giao dịch " + itemTitle + " đã tự hủy vì không có bàn giao nào sau khi chốt; món đồ đã mở bán lại.",
                    null, request.getItem(), request));
            case PAYMENT_OVERDUE -> Optional.of(new NotificationDraft(request.getOwner(),
                    NotificationType.EXCHANGE_CANCELLED, "Người mua không thanh toán đúng hạn",
                    "Giao dịch " + itemTitle + " đã tự hủy vì người mua không thanh toán trong hạn; món đồ đã mở bán lại.",
                    null, request.getItem(), request));
            case SHIP_OVERDUE -> Optional.of(new NotificationDraft(request.getOwner(),
                    NotificationType.EXCHANGE_CANCELLED, "Giao dịch đã hủy vì quá hạn gửi hàng",
                    "Bạn chưa gửi " + itemTitle + " trong hạn sau khi người mua thanh toán nên giao dịch đã tự hủy"
                            + " và người mua được hoàn tiền.",
                    null, request.getItem(), request));
            case RETURN_DISPUTED -> Optional.of(new NotificationDraft(request.getRequester(),
                    NotificationType.EXCHANGE_RETURN, "Người bán báo hàng trả về không đúng",
                    request.getOwner().getFullName() + " báo " + itemTitle + " gửi trả về không đúng như lúc giao."
                            + " Ban quản trị sẽ so ảnh/video lúc bạn gửi trả với lúc người bán mở hàng rồi quyết định.",
                    null, request.getItem(), request));
            default -> Optional.empty();
        };
    }

    public static NotificationDraft forPayment(PaymentEvent event) {
        Payment payment = event.payment();
        ExchangeRequest request = payment.getExchangeRequest();
        Item item = request.getItem();
        String itemTitle = quote(item.getTitle());
        return switch (event.type()) {
            case RECEIVED -> new NotificationDraft(payment.getPayee(), NotificationType.PAYMENT_RECEIVED,
                    "Người mua đã thanh toán " + itemTitle,
                    payment.getPayer().getFullName() + " đã thanh toán " + vnd(payment.getAmount()) + ". "
                            + (request.isShipping()
                                    ? "Hãy gửi hàng trong 3 ngày và nhập mã vận đơn, nếu không giao dịch sẽ tự hủy."
                                    : "CampusFlow giữ tiền đến khi người mua xác nhận đã nhận đồ."),
                    payment.getPayer(), item, request);
            case REFUND_PENDING -> new NotificationDraft(payment.getPayer(), NotificationType.PAYMENT_REFUND_PENDING,
                    "Bạn sẽ được hoàn tiền cho " + itemTitle,
                    "Khoản " + vnd(payment.refundDue())
                            + " sẽ được ban quản trị chuyển lại cho bạn. Kiểm tra tài khoản nhận tiền trong Cài đặt"
                            + " để nhận nhanh hơn.",
                    null, item, request);
            case REFUND_SENT -> new NotificationDraft(payment.getPayer(), NotificationType.PAYOUT_SENT,
                    "Đã hoàn tiền cho " + itemTitle,
                    "Ban quản trị đã chuyển " + vnd(payment.refundDue()) + " vào tài khoản " + payment.getPayoutAccount()
                            + " (mã giao dịch " + payment.getRefundReference() + ").",
                    null, item, request);
            case PAYOUT_SENT -> new NotificationDraft(payment.getPayee(), NotificationType.PAYOUT_SENT,
                    "Đã chuyển tiền bán " + itemTitle,
                    "Ban quản trị đã chuyển " + vnd(payment.payoutDue()) + " vào tài khoản " + payment.getPayoutAccount()
                            + " (mã giao dịch " + payment.getPayoutReference() + ").",
                    null, item, request);
        };
    }

    private static final java.time.format.DateTimeFormatter MEETUP_TIME =
            java.time.format.DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM").withZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));

    public static NotificationDraft forMeetupProposed(com.campusflow.meetup.entity.Meetup meetup, User actor, User recipient) {
        ExchangeRequest request = meetup.getExchangeRequest();
        return new NotificationDraft(recipient, NotificationType.MEETUP_PROPOSED,
                "Đề xuất lịch hẹn cho " + quote(request.getItem().getTitle()),
                actor.getFullName() + " đề xuất gặp lúc " + MEETUP_TIME.format(meetup.getMeetAt()) + " tại " + meetup.placeName()
                        + ". Mở giao dịch để xác nhận hoặc đổi lịch.",
                actor, request.getItem(), request);
    }

    public static NotificationDraft forMeetupConfirmed(com.campusflow.meetup.entity.Meetup meetup, User actor, User recipient) {
        ExchangeRequest request = meetup.getExchangeRequest();
        return new NotificationDraft(recipient, NotificationType.MEETUP_CONFIRMED,
                "Lịch hẹn đã được xác nhận",
                actor.getFullName() + " đã xác nhận gặp lúc " + MEETUP_TIME.format(meetup.getMeetAt()) + " tại " + meetup.placeName() + ".",
                actor, request.getItem(), request);
    }

    public static NotificationDraft forMeetupReminder(com.campusflow.meetup.entity.Meetup meetup, User recipient) {
        ExchangeRequest request = meetup.getExchangeRequest();
        return new NotificationDraft(recipient, NotificationType.MEETUP_REMINDER,
                "Sắp đến giờ hẹn bàn giao",
                "Bạn có hẹn lúc " + MEETUP_TIME.format(meetup.getMeetAt()) + " tại " + meetup.placeName() + " cho "
                        + quote(request.getItem().getTitle()) + ". Nhớ kiểm tra đồ trước khi bấm \"Đã nhận được đồ\".",
                null, request.getItem(), request);
    }

    public static NotificationDraft forFollowedSellerListed(Item item, User follower) {
        return new NotificationDraft(follower, NotificationType.FOLLOWED_SELLER_LISTED,
                item.getOwner().getFullName() + " vừa đăng món mới",
                quote(item.getTitle()) + " · " + (item.getItemType() == com.campusflow.item.entity.ItemType.SALE ? vnd(item.getPrice())
                        : item.getItemType() == com.campusflow.item.entity.ItemType.GIVEAWAY ? "Cho tặng" : "Trao đổi"),
                item.getOwner(), item, null);
    }

    private static final java.util.Map<com.campusflow.dispute.entity.DisputeReason, String> DISPUTE_REASONS = java.util.Map.of(
            com.campusflow.dispute.entity.DisputeReason.COUNTERFEIT, "hàng giả / hàng nhái",
            com.campusflow.dispute.entity.DisputeReason.NOT_AS_DESCRIBED, "không đúng mô tả",
            com.campusflow.dispute.entity.DisputeReason.DAMAGED, "hư hỏng",
            com.campusflow.dispute.entity.DisputeReason.MISSING_PARTS, "thiếu phụ kiện",
            com.campusflow.dispute.entity.DisputeReason.OTHER, "lý do khác");

    public static NotificationDraft forDisputeResponded(com.campusflow.dispute.entity.Dispute dispute) {
        ExchangeRequest request = dispute.getExchangeRequest();
        return new NotificationDraft(request.getRequester(), NotificationType.DISPUTE_RESPONDED,
                "Người bán đã phản hồi khiếu nại",
                request.getOwner().getFullName() + " đã trả lời khiếu nại về " + quote(request.getItem().getTitle())
                        + ". Ban quản trị sẽ xem bằng chứng của hai bên.",
                request.getOwner(), request.getItem(), request);
    }

    public static NotificationDraft forDisputeResolved(com.campusflow.dispute.entity.Dispute dispute, User recipient) {
        ExchangeRequest request = dispute.getExchangeRequest();
        boolean buyerWon = dispute.getStatus() == com.campusflow.dispute.entity.DisputeStatus.RESOLVED_FOR_BUYER;
        String outcome = buyerWon ? "Khiếu nại được chấp nhận (nghiêng về người mua)." : "Khiếu nại không được chấp nhận (nghiêng về người bán).";
        return new NotificationDraft(recipient, NotificationType.DISPUTE_RESOLVED,
                "Kết quả khiếu nại về " + quote(request.getItem().getTitle()),
                outcome + (dispute.getResolutionNote() == null ? "" : " Ghi chú: " + truncate(dispute.getResolutionNote(), 250)),
                null, request.getItem(), request);
    }

    public static NotificationDraft forUrgentResponse(com.campusflow.urgent.entity.UrgentRequest request, User helper) {
        return new NotificationDraft(request.getUser(), NotificationType.URGENT_RESPONSE,
                helper.getFullName() + " có thể giúp bạn",
                "Về yêu cầu cần gấp: " + quote(truncate(request.getContent(), 80)) + ". Mở để chọn người giúp.",
                helper, null, null);
    }

    public static NotificationDraft forUrgentHelperChosen(com.campusflow.urgent.entity.UrgentRequest request) {
        return new NotificationDraft(request.getHelper(), NotificationType.URGENT_HELPER_CHOSEN,
                request.getUser().getFullName() + " đã chọn bạn giúp",
                "Yêu cầu: " + quote(truncate(request.getContent(), 80)) + ". Mở để xem thông tin liên hệ và đến chỗ hẹn.",
                request.getUser(), null, null);
    }

    private static String vnd(java.math.BigDecimal amount) {
        return amount == null ? "" : java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("vi-VN")).format(amount) + " đ";
    }

    public static NotificationDraft forReview(Review review) {
        ExchangeRequest request = review.getExchangeRequest();
        return new NotificationDraft(review.getReviewee(), NotificationType.REVIEW_RECEIVED,
                "Bạn nhận được đánh giá " + review.getRating() + "★",
                review.getReviewer().getFullName() + " đã đánh giá bạn " + review.getRating()
                        + "★ sau giao dịch " + quote(request.getItem().getTitle()) + ".",
                review.getReviewer(), request.getItem(), request);
    }

    public static NotificationDraft forReportHandled(Report report) {
        String target = switch (report.getTargetType()) {
            case ITEM -> "tin " + quote(report.getTargetItem().getTitle());
            case REVIEW -> "đánh giá của " + report.getTargetUser().getFullName();
            case COMMENT -> "bình luận của " + report.getTargetUser().getFullName();
            case USER -> "người dùng " + report.getTargetUser().getFullName();
        };
        String message = report.getStatus() == ReportStatus.DISMISSED
                ? "Báo cáo của bạn về " + target + " đã được xem xét và chưa thấy vi phạm quy định."
                : "Cảm ơn bạn! Báo cáo về " + target + " đã được xử lý.";
        return new NotificationDraft(report.getReporter(), NotificationType.REPORT_RESOLVED,
                "Báo cáo đã được xem xét", message, null, report.getTargetItem(), null);
    }

    /** The moderator is not named, to protect them from harassment. */
    public static NotificationDraft forItemRemoved(Item item, String reason) {
        String why = reason == null || reason.isBlank() ? "vi phạm quy định cộng đồng" : reason.strip();
        return new NotificationDraft(item.getOwner(), NotificationType.ITEM_REMOVED,
                "Tin " + quote(item.getTitle()) + " đã bị gỡ",
                "Kiểm duyệt viên đã gỡ tin của bạn. Lý do: " + truncate(why, 300) + ".",
                null, item, null);
    }

    public static NotificationDraft forItemExpired(Item item, long days) {
        return new NotificationDraft(item.getOwner(), NotificationType.ITEM_EXPIRED,
                "Tin " + quote(item.getTitle()) + " đã tự ẩn",
                "Tin đã " + days + " ngày không được làm mới nên được ẩn để trang chủ luôn có đồ còn dùng được. "
                        + "Nếu món đồ vẫn còn, hãy mở tin và bấm \"Hiện\" để đăng lại.",
                null, item, null);
    }

    public static NotificationDraft forWantedMatch(WantedPost post, Item item) {
        return new NotificationDraft(post.getUser(), NotificationType.WANTED_MATCH,
                "Có món phù hợp với tin “Cần tìm” của bạn",
                quote(item.getTitle()) + " vừa được đăng, khớp với " + quote(post.getTitle()) + ". Xem ngay kẻo lỡ!",
                item.getOwner(), item, null);
    }

    public static NotificationDraft forReviewReplied(Review review) {
        ExchangeRequest request = review.getExchangeRequest();
        return new NotificationDraft(review.getReviewer(), NotificationType.REVIEW_REPLIED,
                review.getReviewee().getFullName() + " đã trả lời đánh giá của bạn",
                truncate(review.getReply(), 300),
                review.getReviewee(), request.getItem(), request);
    }

    public static NotificationDraft forReviewUpdated(Review review, boolean resolved) {
        ExchangeRequest request = review.getExchangeRequest();
        String name = review.getReviewer().getFullName();
        return resolved
                ? new NotificationDraft(review.getReviewee(), NotificationType.REVIEW_UPDATED,
                        name + " đã đánh dấu đánh giá là \"Đã được giải quyết\"",
                        "Cảm ơn hai bạn đã cùng giải quyết. Từ giờ đánh giá này chỉ có thể được nâng sao, không bị hạ.",
                        review.getReviewer(), request.getItem(), request)
                : new NotificationDraft(review.getReviewee(), NotificationType.REVIEW_UPDATED,
                        name + " đã sửa đánh giá về bạn",
                        "Đánh giá mới: " + review.getRating() + " sao.",
                        review.getReviewer(), request.getItem(), request);
    }

    /** A private message about a review; the recipient is the other side. */
    public static NotificationDraft forReviewMessage(Review review, Long senderId) {
        ExchangeRequest request = review.getExchangeRequest();
        boolean fromWriter = review.isWrittenBy(senderId);
        var sender = fromWriter ? review.getReviewer() : review.getReviewee();
        var recipient = fromWriter ? review.getReviewee() : review.getReviewer();
        return new NotificationDraft(recipient, NotificationType.REVIEW_MESSAGE,
                sender.getFullName() + " nhắn tin về đánh giá",
                "Mở giao dịch để xem và trả lời trong mục \"Giải quyết với người đánh giá\".",
                sender, request.getItem(), request);
    }

    public static NotificationDraft forReviewHidden(Review review, String reason) {
        String why = reason == null || reason.isBlank() ? "vi phạm quy định cộng đồng" : reason.strip();
        return new NotificationDraft(review.getReviewer(), NotificationType.REVIEW_HIDDEN,
                "Đánh giá của bạn đã bị ẩn",
                "Kiểm duyệt viên đã ẩn đánh giá của bạn cho " + review.getReviewee().getFullName()
                        + ". Lý do: " + truncate(why, 300) + ". Bạn có thể liên hệ ban quản trị qua mục Hỗ trợ.",
                null, null, review.getExchangeRequest());
    }

    /** The moderation team wrote in a ticket; the moderator stays anonymous. */
    public static NotificationDraft forSupportReply(SupportTicket ticket, String message) {
        return new NotificationDraft(ticket.getUser(), NotificationType.SUPPORT_REPLY,
                "Ban quản trị đã trả lời: " + truncate(ticket.getSubject(), 120),
                truncate(message, 300), null, null, null, ticket);
    }

    /**
     * The item owner hears about every comment on their listing; the author of the original comment
     * hears about replies to it. Nobody is told twice about the same comment.
     */
    public static List<NotificationDraft> forComment(ItemComment comment) {
        Item item = comment.getItem();
        User author = comment.getAuthor();
        String text = truncate(comment.getContent(), 300);
        List<NotificationDraft> drafts = new ArrayList<>();
        User parentAuthor = comment.getParent() == null ? null : comment.getParent().getAuthor();
        if (parentAuthor != null) {
            drafts.add(new NotificationDraft(parentAuthor, NotificationType.COMMENT_REPLIED,
                    author.getFullName() + " đã trả lời bình luận của bạn", text, author, item, null));
        }
        if (parentAuthor == null || !parentAuthor.getId().equals(item.getOwner().getId())) {
            drafts.add(new NotificationDraft(item.getOwner(), NotificationType.ITEM_COMMENTED,
                    author.getFullName() + " đã bình luận về " + quote(item.getTitle()), text, author, item, null));
        }
        return drafts;
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static String requestVerb(Item item) {
        return switch (item.getItemType()) {
            case GIVEAWAY -> "muốn nhận";
            case SALE -> "muốn mua";
            case EXCHANGE -> "muốn đổi lấy";
        };
    }

    /** Quotes an item title, shortened so the notification stays within its column limits. */
    static String quote(String title) {
        String shortTitle = title.length() > MAX_ITEM_TITLE ? title.substring(0, MAX_ITEM_TITLE - 1) + "…" : title;
        return "“" + shortTitle + "”";
    }
}
