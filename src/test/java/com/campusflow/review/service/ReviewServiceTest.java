package com.campusflow.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.item.entity.Item;
import com.campusflow.moderation.repository.ReportRepository;
import com.campusflow.moderation.service.AutoModerationService;
import com.campusflow.moderation.service.ContentFilter;
import com.campusflow.review.dto.ReviewMediationRequest;
import com.campusflow.review.dto.ReviewRequest;
import com.campusflow.review.dto.ReviewResponse;
import com.campusflow.review.entity.LowRatingReason;
import com.campusflow.review.entity.Review;
import com.campusflow.review.entity.ReviewDealKind;
import com.campusflow.review.event.ReviewCreatedEvent;
import com.campusflow.review.repository.ReviewEditRepository;
import com.campusflow.review.repository.ReviewMessageRepository;
import com.campusflow.review.repository.ReviewRepository;
import com.campusflow.support.repository.SupportTicketRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class ReviewServiceTest {

    @Mock
    private ReviewRepository reviewRepository;
    @Mock
    private ReviewEditRepository editRepository;
    @Mock
    private ReviewMessageRepository messageRepository;
    @Mock
    private ExchangeRequestRepository exchangeRequestRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ReportRepository reportRepository;
    @Mock
    private DisputeRepository disputeRepository;
    @Mock
    private SupportTicketRepository ticketRepository;
    @Mock
    private ApplicationEventPublisher events;
    @Mock
    private ContentFilter contentFilter;
    @Mock
    private AutoModerationService autoModeration;
    @Mock
    private AuditService auditService;
    @InjectMocks
    private ReviewService service;

    private User owner;
    private User requester;
    private ExchangeRequest exchange;

    @BeforeEach
    void setUp() {
        owner = User.builder().id(1L).fullName("Owner").build();
        requester = User.builder().id(2L).fullName("Req").build();
        Item item = Item.builder().id(10L).owner(owner).title("Giai tich 1").build();
        exchange = ExchangeRequest.builder().id(100L).item(item).requester(requester)
                .status(ExchangeStatus.COMPLETED).receiverConfirmed(true).build();
        lenient().when(exchangeRequestRepository.findWithDetailsById(100L)).thenReturn(Optional.of(exchange));
        lenient().when(userRepository.getReferenceById(2L)).thenReturn(requester);
        lenient().when(reviewRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(disputeRepository.findByExchangeRequestId(100L)).thenReturn(Optional.empty());
    }

    @Test
    void requesterReviewsOwnerAndReputationIsRecomputed() {
        Review earlier = Review.builder().rating(5).dealKind(ReviewDealKind.VIA_CAMPUSFLOW).build();
        when(reviewRepository.findAllByRevieweeIdAndHiddenFalse(1L)).thenReturn(List.of(earlier, earlier));

        ReviewResponse response = service.create(2L, 100L, new ReviewRequest(5, " Great "));

        ArgumentCaptor<Review> saved = ArgumentCaptor.forClass(Review.class);
        verify(reviewRepository).save(saved.capture());
        assertThat(saved.getValue().getReviewee()).isSameAs(owner);
        assertThat(saved.getValue().getDealKind()).isEqualTo(ReviewDealKind.IN_PERSON);
        assertThat(response.comment()).isEqualTo("Great");
        // prior 2 x 4.0 plus two paid 5-star reviews: (8 + 10) / 4
        assertThat(owner.getReputationScore()).isEqualByComparingTo("4.50");
        assertThat(owner.getReviewCount()).isEqualTo(2);
        verify(events).publishEvent(new ReviewCreatedEvent(saved.getValue()));
    }

    @Test
    void paidDealsCountMoreThanUnconfirmedOnes() {
        Review paidFive = Review.builder().rating(5).dealKind(ReviewDealKind.VIA_CAMPUSFLOW).build();
        Review unconfirmedOne = Review.builder().rating(1).dealKind(ReviewDealKind.UNCONFIRMED).build();

        // (2*4 + 1*5 + 0.25*1) / 3.25
        assertThat(ReviewService.weightedScore(List.of(paidFive, unconfirmedOne))).isCloseTo(4.077, org.assertj.core.data.Offset.offset(0.01));
        // A single bad review cannot sink a new account.
        assertThat(ReviewService.weightedScore(List.of(Review.builder().rating(1).build()))).isGreaterThan(3.0);
    }

    @Test
    void dealKindFollowsHowTheDealWasConfirmedAndPaid() {
        assertThat(ReviewService.dealKindOf(exchange)).isEqualTo(ReviewDealKind.IN_PERSON);
        exchange.setPaidAt(Instant.now());
        assertThat(ReviewService.dealKindOf(exchange)).isEqualTo(ReviewDealKind.VIA_CAMPUSFLOW);
        exchange.setReceiverConfirmed(false);
        assertThat(ReviewService.dealKindOf(exchange)).isEqualTo(ReviewDealKind.UNCONFIRMED);
    }

    @Test
    void lowRatingNeedsReasonAndExplanation() {
        assertThatThrownBy(() -> service.create(2L, 100L, new ReviewRequest(1, "Tệ quá, không như mô tả chút nào")))
                .hasMessageContaining("what went wrong");
        assertThatThrownBy(() -> service.create(2L, 100L, new ReviewRequest(2, "tệ", LowRatingReason.RUDE)))
                .hasMessageContaining("at least 20");
        verify(reviewRepository, never()).save(any());
    }

    @Test
    void itemComplaintWithoutAnyReportedProblemIsFlagged() {
        service.create(2L, 100L, new ReviewRequest(1, "Sách bị rách nhiều trang, không như mô tả", LowRatingReason.NOT_AS_DESCRIBED));

        ArgumentCaptor<Review> saved = ArgumentCaptor.forClass(Review.class);
        verify(reviewRepository).save(saved.capture());
        assertThat(saved.getValue().isContradictsDeal()).isTrue();
        assertThat(saved.getValue().getLowRatingReason()).isEqualTo(LowRatingReason.NOT_AS_DESCRIBED);
    }

    @Test
    void lowRatingRightAfterReceivingOneIsFlaggedAsRetaliation() {
        Review received = Review.builder().rating(1).createdAt(Instant.now().minus(Duration.ofHours(1))).build();
        when(reviewRepository.findByExchangeRequestIdAndReviewerId(100L, 1L)).thenReturn(Optional.of(received));

        service.create(2L, 100L, new ReviewRequest(1, "Người bán thái độ rất khó chịu khi gặp", LowRatingReason.RUDE));

        ArgumentCaptor<Review> saved = ArgumentCaptor.forClass(Review.class);
        verify(reviewRepository).save(saved.capture());
        assertThat(saved.getValue().isSuspectedRetaliation()).isTrue();
    }

    @Test
    void ratingCanBeRaisedButNotLoweredAfterTheFirstDay() {
        Review review = existingReview(3, Instant.now().minus(Duration.ofDays(3)));

        assertThatThrownBy(() -> service.update(2L, 50L, new ReviewRequest(2, "Thật ra còn tệ hơn tôi nghĩ nhiều", LowRatingReason.OTHER)))
                .hasMessageContaining("only raised");

        ReviewResponse raised = service.update(2L, 50L, new ReviewRequest(5, "Đã được đền bù, rất ổn"));
        assertThat(raised.rating()).isEqualTo(5);
        assertThat(review.getEditCount()).isEqualTo(1);
        verify(editRepository).save(any());
    }

    @Test
    void resolvedReviewCannotBeLoweredEvenOnTheFirstDay() {
        Review review = existingReview(4, Instant.now().minus(Duration.ofHours(2)));
        review.setResolvedAt(Instant.now());

        assertThatThrownBy(() -> service.update(2L, 50L, new ReviewRequest(3, null)))
                .hasMessageContaining("only raised");
    }

    @Test
    void reviewCanOnlyBeChangedTwiceAndOnlyByItsWriter() {
        Review review = existingReview(3, Instant.now().minus(Duration.ofDays(1)));
        review.setEditCount(Review.MAX_EDITS);

        assertThatThrownBy(() -> service.update(2L, 50L, new ReviewRequest(5, null))).hasMessageContaining("twice");
        assertThatThrownBy(() -> service.update(1L, 50L, new ReviewRequest(5, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void onlyTheReviewedPersonCanReportExtortion() {
        existingReview(1, Instant.now());

        assertThatThrownBy(() -> service.requestMediation(2L, 50L,
                new ReviewMediationRequest(ReviewMediationRequest.Reason.EXTORTION, "Người kia đòi tiền tôi")))
                .hasMessageContaining("Only the reviewed person");
        verify(reportRepository, never()).save(any());
    }

    @Test
    void cannotReviewUnfinishedExchange() {
        exchange.setStatus(ExchangeStatus.ACCEPTED);

        assertThatThrownBy(() -> service.create(2L, 100L, new ReviewRequest(5, null)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(reviewRepository, never()).save(any());
    }

    @Test
    void cannotReviewTwice() {
        when(reviewRepository.existsByExchangeRequestIdAndReviewerId(100L, 2L)).thenReturn(true);

        assertThatThrownBy(() -> service.create(2L, 100L, new ReviewRequest(4, null)))
                .hasMessageContaining("already reviewed");
    }

    @Test
    void outsiderCannotReview() {
        assertThatThrownBy(() -> service.create(3L, 100L, new ReviewRequest(1, "spam")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private Review existingReview(int rating, Instant createdAt) {
        Review review = Review.builder().id(50L).exchangeRequest(exchange).reviewer(requester).reviewee(owner)
                .rating(rating).createdAt(createdAt).build();
        lenient().when(reviewRepository.findWithDetailsById(50L)).thenReturn(Optional.of(review));
        return review;
    }
}
