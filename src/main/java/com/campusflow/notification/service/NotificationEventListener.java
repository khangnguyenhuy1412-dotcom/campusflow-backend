package com.campusflow.notification.service;

import com.campusflow.payment.event.PaymentEvent;
import com.campusflow.comment.event.CommentCreatedEvent;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.moderation.event.ItemRemovedEvent;
import com.campusflow.moderation.event.ReportHandledEvent;
import com.campusflow.review.event.ReviewCreatedEvent;
import com.campusflow.review.event.ReviewHiddenEvent;
import com.campusflow.review.event.ReviewMessageEvent;
import com.campusflow.review.event.ReviewRepliedEvent;
import com.campusflow.review.event.ReviewUpdatedEvent;
import com.campusflow.support.event.SupportMessageSentEvent;
import com.campusflow.wanted.event.WantedMatchFoundEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Turns domain events into notifications. Runs synchronously inside the publisher's transaction:
 * if the exchange action rolls back, its notification is rolled back with it.
 */
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationService notificationService;

    @EventListener
    public void onExchangeEvent(ExchangeEvent event) {
        notificationService.create(NotificationMessages.forExchange(event));
        NotificationMessages.forExchangeOtherSide(event).ifPresent(notificationService::create);
    }

    @EventListener
    public void onPaymentEvent(PaymentEvent event) {
        notificationService.create(NotificationMessages.forPayment(event));
    }

    @EventListener
    public void onReviewCreated(ReviewCreatedEvent event) {
        notificationService.create(NotificationMessages.forReview(event.review()));
    }

    @EventListener
    public void onReportHandled(ReportHandledEvent event) {
        // Automatic reports have nobody to thank
        if (event.report().getReporter() != null) {
            notificationService.create(NotificationMessages.forReportHandled(event.report()));
        }
    }

    @EventListener
    public void onItemRemoved(ItemRemovedEvent event) {
        notificationService.create(NotificationMessages.forItemRemoved(event.item(), event.reason()));
    }

    @EventListener
    public void onWantedMatch(WantedMatchFoundEvent event) {
        notificationService.create(NotificationMessages.forWantedMatch(event.post(), event.item()));
    }

    @EventListener
    public void onReviewReplied(ReviewRepliedEvent event) {
        notificationService.create(NotificationMessages.forReviewReplied(event.review()));
    }

    @EventListener
    public void onReviewUpdated(ReviewUpdatedEvent event) {
        notificationService.create(NotificationMessages.forReviewUpdated(event.review(), event.resolved()));
    }

    @EventListener
    public void onReviewMessage(ReviewMessageEvent event) {
        notificationService.create(NotificationMessages.forReviewMessage(event.review(), event.senderId()));
    }

    @EventListener
    public void onReviewHidden(ReviewHiddenEvent event) {
        notificationService.create(NotificationMessages.forReviewHidden(event.review(), event.reason()));
    }

    @EventListener
    public void onComment(CommentCreatedEvent event) {
        NotificationMessages.forComment(event.comment()).forEach(notificationService::create);
    }

    /** Only staff messages notify the user; staff watch the ticket queue instead. */
    @EventListener
    public void onSupportMessage(SupportMessageSentEvent event) {
        if (event.fromStaff()) {
            notificationService.create(NotificationMessages.forSupportReply(event.ticket(), event.userView().summary()));
        }
    }
}
