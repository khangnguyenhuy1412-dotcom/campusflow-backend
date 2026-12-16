package com.campusflow.exchange.service;

import com.campusflow.block.service.BlockService;
import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.config.ExchangeProperties;
import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.exchange.dto.CreateExchangeRequest;
import com.campusflow.exchange.dto.StaffDealDecisionRequest;
import com.campusflow.exchange.entity.DeliveryMethod;
import com.campusflow.exchange.dto.ExchangeRequestResponse;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.entity.ReturnReason;
import com.campusflow.dispute.repository.EvidenceFileRepository;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.exchange.event.ExchangeEventType;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.entity.ItemType;
import com.campusflow.moderation.event.StaffAlertEvent;
import com.campusflow.item.repository.ItemRepository;
import com.campusflow.trust.service.TrustService;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Locale;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.campusflow.exchange.dto.PriceOfferResponse;
import com.campusflow.exchange.entity.OfferParty;
import com.campusflow.exchange.entity.PriceOffer;
import com.campusflow.exchange.repository.PriceOfferRepository;
import java.math.BigDecimal;

/**
 * The exchange state machine (see {@link ExchangeStatus}). Every transition checks who may do it
 * and from which status; item statuses are updated in the same transaction. Changes lock the
 * affected item rows first (see {@link #lock}), and rows are versioned as a second safety net,
 * so two conflicting actions at the same moment can never both succeed.
 */
@Service
@RequiredArgsConstructor
public class ExchangeService {

    /** Proposals per deal, both sides together; enough to haggle, not to spam. */
    static final int MAX_PRICE_OFFERS = 10;

    private static final Set<ExchangeStatus> ACTIVE = EnumSet.of(ExchangeStatus.PENDING, ExchangeStatus.ACCEPTED);
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final ExchangeRequestRepository exchangeRequestRepository;
    private final ItemRepository itemRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher events;
    private final EntityManager entityManager;
    private final BlockService blockService;
    private final PriceOfferRepository priceOfferRepository;
    private final ExchangeProperties properties;
    private final AuditService auditService;
    private final TrustService trustService;
    private final EvidenceFileRepository evidenceRepository;

    @Transactional
    public ExchangeRequestResponse create(Long userId, CreateExchangeRequest request) {
        Item item = itemRepository.findWithDetailsById(request.itemId())
                .filter(found -> found.getStatus() != ItemStatus.HIDDEN)
                .orElseThrow(() -> ApiException.notFound("Item not found"));
        if (item.isOwnedBy(userId)) {
            throw ApiException.badRequest("You cannot send a request for your own item");
        }
        if (item.getStatus() != ItemStatus.AVAILABLE) {
            throw ApiException.conflict("This item is no longer available");
        }
        blockService.requireNoBlock(userId, item.getOwner().getId());
        trustService.requireCanTrade(userId);
        if (exchangeRequestRepository.existsByItemIdAndRequesterIdAndStatusIn(item.getId(), userId, ACTIVE)) {
            throw ApiException.conflict("You already have an open request for this item");
        }

        Item offeredItem = resolveOfferedItem(userId, item, request.offeredItemId());
        if (item.getItemType() == ItemType.EXCHANGE && offeredItem == null
                && (request.message() == null || request.message().strip().length() < 5)) {
            throw ApiException.badRequest("Say what you offer in exchange, or pick one of your listings");
        }
        DeliveryMethod deliveryMethod = request.deliveryMethod() == null ? DeliveryMethod.MEETUP : request.deliveryMethod();
        String shippingAddress = trimToNull(request.shippingAddress());
        if (deliveryMethod == DeliveryMethod.SHIPPING) {
            if (item.getItemType() == ItemType.EXCHANGE) {
                throw ApiException.badRequest("Swaps happen in person; choose a meetup");
            }
            if (item.getItemType() == ItemType.SALE) {
                requireNegotiable(item, "Only priced listings can be shipped, because the price is paid online");
            }
            if (!item.isShippingAvailable()) {
                throw ApiException.badRequest("The seller does not ship this item; ask for a meetup instead");
            }
            if (shippingAddress == null || shippingAddress.length() < 10) {
                throw ApiException.badRequest("Enter the recipient's name, phone number and full address for shipping");
            }
        } else {
            shippingAddress = null;
        }
        BigDecimal offerPrice = request.offerPrice();
        if (offerPrice != null) {
            requireNegotiable(item);
            if (offerPrice.compareTo(item.getPrice()) >= 0) {
                throw ApiException.badRequest("An offer must be below the listing price; send a normal request instead");
            }
        }
        User requester = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        ExchangeRequest saved = exchangeRequestRepository.save(ExchangeRequest.builder()
                .item(item)
                .requester(requester)
                .offeredItem(offeredItem)
                .message(trimToNull(request.message()))
                .offerPrice(offerPrice)
                .offerBy(offerPrice == null ? null : OfferParty.REQUESTER)
                .deliveryMethod(deliveryMethod)
                .shippingAddress(shippingAddress)
                .build());
        if (offerPrice != null) {
            priceOfferRepository.save(PriceOffer.builder().exchangeRequest(saved).byOwner(false).amount(offerPrice).build());
        }
        events.publishEvent(new ExchangeEvent(saved, ExchangeEventType.REQUESTED, userId));
        return ExchangeRequestResponse.from(saved, userId);
    }

    /**
     * Owner accepts: both items are reserved and all other pending requests for the item are rejected.
     * With a price negotiation, the owner accepts the buyer's latest offer; after a counter-offer it is
     * the buyer's turn (see {@link #acceptCounterOffer}).
     */
    @Transactional
    public ExchangeRequestResponse accept(Long userId, Long requestId) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireStatus(request, ExchangeStatus.PENDING);
        if (request.getOfferBy() == OfferParty.OWNER) {
            throw ApiException.conflict("Waiting for the buyer to answer your counter-offer");
        }
        trustService.requireCanTrade(userId);
        return acceptDeal(request, userId);
    }

    /** The buyer agrees to the seller's counter-offer, which closes the deal at that price. */
    @Transactional
    public ExchangeRequestResponse acceptCounterOffer(Long userId, Long requestId) {
        ExchangeRequest request = lock(loadAsParticipant(userId, requestId));
        if (!request.isRequester(userId)) {
            throw ApiException.forbidden("Only the buyer can accept a counter-offer");
        }
        requireStatus(request, ExchangeStatus.PENDING);
        if (request.getOfferBy() != OfferParty.OWNER) {
            throw ApiException.conflict("There is no counter-offer to accept");
        }
        return acceptDeal(request, userId);
    }

    /**
     * Either side proposes a new price when it is their turn: the seller answers the buyer's offer,
     * the buyer answers the seller's counter-offer. At most {@value #MAX_PRICE_OFFERS} proposals per deal.
     */
    @Transactional
    public ExchangeRequestResponse counterOffer(Long userId, Long requestId, BigDecimal amount) {
        ExchangeRequest request = lock(loadAsParticipant(userId, requestId));
        requireStatus(request, ExchangeStatus.PENDING);
        requireNegotiable(request.getItem());
        boolean byOwner = request.isOwner(userId);
        OfferParty party = byOwner ? OfferParty.OWNER : OfferParty.REQUESTER;
        if (request.getOfferBy() == null && byOwner) {
            throw ApiException.conflict("The buyer accepted your price; there is nothing to negotiate");
        }
        if (request.getOfferBy() == party) {
            throw ApiException.conflict("Wait for the other person to answer your last offer");
        }
        if (amount.compareTo(request.getItem().getPrice()) > 0) {
            throw ApiException.badRequest("An offer cannot be above the listing price");
        }
        if (request.getOfferPrice() != null && amount.compareTo(request.getOfferPrice()) == 0) {
            throw ApiException.badRequest("Propose a different price, or accept the current one");
        }
        if (priceOfferRepository.countByExchangeRequestId(requestId) >= MAX_PRICE_OFFERS) {
            throw ApiException.conflict("Too many offers; accept the last one or cancel the request");
        }
        request.setOfferPrice(amount);
        request.setOfferBy(party);
        priceOfferRepository.save(PriceOffer.builder().exchangeRequest(request).byOwner(byOwner).amount(amount).build());
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.COUNTER_OFFERED, userId));
        return ExchangeRequestResponse.from(request, userId);
    }

    @Transactional(readOnly = true)
    public List<PriceOfferResponse> priceHistory(Long userId, Long requestId) {
        loadAsParticipant(userId, requestId);
        return priceOfferRepository.findByExchangeRequestIdOrderByIdAsc(requestId).stream()
                .map(PriceOfferResponse::from)
                .toList();
    }

    private ExchangeRequestResponse acceptDeal(ExchangeRequest request, Long actorId) {
        Item item = request.getItem();
        Item offeredItem = request.getOfferedItem();
        if (item.getStatus() != ItemStatus.AVAILABLE) {
            throw ApiException.conflict("This item is no longer available");
        }
        if (offeredItem != null && offeredItem.getStatus() != ItemStatus.AVAILABLE) {
            throw ApiException.conflict("The offered item is no longer available");
        }

        item.setStatus(ItemStatus.IN_TRANSACTION);
        if (offeredItem != null) {
            offeredItem.setStatus(ItemStatus.IN_TRANSACTION);
        }
        if (item.getItemType() == ItemType.SALE) {
            request.setAgreedPrice(request.getOfferPrice() != null ? request.getOfferPrice() : item.getPrice());
        }
        Instant now = Instant.now();
        request.setAcceptedAt(now);
        if (item.getItemType() == ItemType.SALE && request.requiresPrepayment()) {
            request.setPayBy(now.plus(properties.payWindow()));
        }
        transition(request, ExchangeStatus.ACCEPTED, ExchangeEventType.ACCEPTED, actorId);
        exchangeRequestRepository.findByItemIdAndStatus(item.getId(), ExchangeStatus.PENDING).stream()
                .filter(other -> !other.getId().equals(request.getId()))
                .forEach(other -> transition(other, ExchangeStatus.REJECTED, ExchangeEventType.AUTO_REJECTED, null));
        return ExchangeRequestResponse.from(request, actorId);
    }

    /** Only priced SALE listings can be negotiated. */
    private static void requireNegotiable(Item item) {
        requireNegotiable(item, "Only priced listings can be negotiated");
    }

    private static void requireNegotiable(Item item, String message) {
        if (item.getItemType() != ItemType.SALE || item.getPrice() == null || item.getPrice().signum() <= 0) {
            throw ApiException.badRequest(message);
        }
    }

    @Transactional
    public ExchangeRequestResponse reject(Long userId, Long requestId) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireStatus(request, ExchangeStatus.PENDING);
        transition(request, ExchangeStatus.REJECTED, ExchangeEventType.REJECTED, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * The requester can withdraw a pending or accepted request; the owner can cancel an
     * accepted deal (a pending one is rejected instead). Reserved items become available again.
     * Once a parcel is on its way the buyer can no longer cancel (they report a problem instead);
     * the seller still can, which refunds the buyer.
     */
    @Transactional
    public ExchangeRequestResponse cancel(Long userId, Long requestId) {
        ExchangeRequest request = lock(loadAsParticipant(userId, requestId));
        boolean allowed = request.isRequester(userId)
                ? request.getStatus().isActive()
                : request.getStatus() == ExchangeStatus.ACCEPTED;
        if (!allowed) {
            throw ApiException.conflict("This request cannot be cancelled in status " + request.getStatus());
        }
        if (request.isRequester(userId) && request.getShippedAt() != null) {
            throw ApiException.conflict("The item has been shipped; report a problem to the team instead of cancelling");
        }
        if (request.getReturnRequestedAt() != null) {
            throw ApiException.conflict("The item is being returned; finish the return instead of cancelling");
        }
        cancelDeal(request, ExchangeEventType.CANCELLED, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    private void cancelDeal(ExchangeRequest request, ExchangeEventType type, Long actorId) {
        if (request.getStatus() == ExchangeStatus.ACCEPTED) {
            request.getItem().setStatus(ItemStatus.AVAILABLE);
            if (request.getOfferedItem() != null) {
                request.getOfferedItem().setStatus(ItemStatus.AVAILABLE);
            }
        }
        transition(request, ExchangeStatus.CANCELLED, type, actorId);
    }

    /**
     * The giver says the item was handed over. Nothing is completed yet: the receiver confirms, or
     * the deal completes by itself after the confirmation window (app.exchanges.confirm-window) unless the receiver objects.
     */
    @Transactional
    public ExchangeRequestResponse markDelivered(Long userId, Long requestId) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.isShipping()) {
            throw ApiException.badRequest("For a shipped item, mark it as shipped with the tracking code");
        }
        if (request.getDeliveredAt() != null) {
            throw ApiException.conflict("You already marked this deal as delivered");
        }
        request.setDeliveredAt(Instant.now());
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.DELIVERED, userId));
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * The seller sent a SHIPPING deal's item, after the buyer paid, and enters the carrier and the
     * waybill number. This counts as "delivered": the buyer confirms on arrival, or the deal completes
     * by itself after the shipping confirmation window.
     */
    @Transactional
    public ExchangeRequestResponse markShipped(Long userId, Long requestId, String carrier, String trackingCode) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (!request.isShipping()) {
            throw ApiException.badRequest("This deal is a meetup; mark it as delivered after handing the item over");
        }
        if (request.isPaidDeal() && request.getPaidAt() == null) {
            throw ApiException.conflict("Wait for the buyer's payment before shipping the item");
        }
        if (request.getShippedAt() != null) {
            throw ApiException.conflict("You already marked this item as shipped");
        }
        Instant now = Instant.now();
        request.setShippedAt(now);
        request.setDeliveredAt(now);
        request.setShippingCarrier(carrier.strip());
        request.setTrackingCode(trackingCode.strip().toUpperCase(Locale.ROOT));
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.SHIPPED, userId));
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * The buyer's online payment arrived (called by the payment module). A SHIPPING seller can ship
     * from now on, and must do so within the ship window.
     */
    @Transactional
    public void recordPayment(Long requestId, Instant paidAt) {
        exchangeRequestRepository.findById(requestId)
                .filter(request -> request.getPaidAt() == null)
                .ifPresent(request -> request.setPaidAt(paidAt));
    }

    /**
     * The receiver confirms they got the item (after checking it). This is the only way a person
     * completes a deal, so a seller can never release a held payment on their own.
     */
    @Transactional
    public ExchangeRequestResponse confirmReceived(Long userId, Long requestId) {
        ExchangeRequest request = lockAsRequester(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.isShipping() && request.getShippedAt() == null) {
            throw ApiException.conflict("The item has not been shipped yet");
        }
        request.setReceiverConfirmed(true);
        finish(request, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * The receiver says they did not get the item after the giver marked it as delivered. The
     * delivery mark is cleared and the deal will not complete automatically any more; it ends when
     * the receiver confirms after all, or when either side cancels (a held payment is refunded).
     */
    @Transactional
    public ExchangeRequestResponse reportNotReceived(Long userId, Long requestId) {
        ExchangeRequest request = lockAsRequester(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.getDeliveredAt() == null) {
            throw ApiException.conflict("The giver has not marked this deal as delivered");
        }
        request.setDeliveredAt(null);
        request.setReceiverObjected(true);
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.NOT_RECEIVED, userId));
        return ExchangeRequestResponse.from(request, userId);
    }

    // ------------------------------------------------------------------ returns
    // After the hand-over the receiver has two choices: accept the item (the deal completes and held
    // money goes to the giver) or send it back. A return needs no proof that the item was faulty; the
    // receiver pays the postage, and the only question left is whether the item came back as it left.

    /** The receiver sends the item back instead of accepting it; the deal no longer completes by itself. */
    @Transactional
    public ExchangeRequestResponse requestReturn(Long userId, Long requestId, ReturnReason reason, String note) {
        ExchangeRequest request = lockAsRequester(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (!request.isPaidDeal()) {
            throw ApiException.badRequest("Only purchases can be returned; for a gift or a swap, report a problem instead");
        }
        if (request.getDeliveredAt() == null) {
            throw ApiException.conflict("You can return an item once it has been handed over or shipped to you");
        }
        if (request.getReturnRequestedAt() != null) {
            throw ApiException.conflict("You already chose to return this item");
        }
        request.setReturnRequestedAt(Instant.now());
        request.setReturnReason(reason);
        request.setReturnNote(trimToNull(note));
        request.setReceiverObjected(true);
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.RETURN_REQUESTED, userId));
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * The receiver sent the item back. A parcel needs the carrier, the waybill number and at least one
     * photo or video of the item as it was packed, so a dispute about its state can be judged.
     */
    @Transactional
    public ExchangeRequestResponse markReturnSent(Long userId, Long requestId, String carrier, String trackingCode) {
        ExchangeRequest request = lockAsRequester(userId, requestId);
        requireReturnInProgress(request);
        if (request.getReturnSentAt() != null) {
            throw ApiException.conflict("You already marked the item as sent back");
        }
        if (request.isShipping()) {
            if (trimToNull(carrier) == null || trimToNull(trackingCode) == null) {
                throw ApiException.badRequest("Enter the carrier and the waybill number of the return parcel");
            }
            if (evidenceSince(request, userId, request.getReturnRequestedAt()) == 0) {
                throw ApiException.badRequest("Add a photo or video of the item as you packed it before sending it back");
            }
            request.setReturnCarrier(carrier.strip());
            request.setReturnTrackingCode(trackingCode.strip().toUpperCase(Locale.ROOT));
        }
        request.setReturnSentAt(Instant.now());
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.RETURN_SENT, userId));
        return ExchangeRequestResponse.from(request, userId);
    }

    /** The giver got the item back as it left: the deal is cancelled and held money refunded to the receiver. */
    @Transactional
    public ExchangeRequestResponse confirmReturnReceived(Long userId, Long requestId) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireReturnInProgress(request);
        cancelDeal(request, ExchangeEventType.RETURNED, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * The giver says the item came back wrong or damaged (called when they report the problem to the
     * team). It needs their photo or video of opening the return; the automatic refund stops and staff
     * compare both sides' evidence.
     */
    @Transactional
    public ExchangeRequestResponse disputeReturn(Long userId, Long requestId, String note) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireReturnInProgress(request);
        if (request.getReturnDisputedAt() != null) {
            throw ApiException.conflict("You already said the returned item came back wrong; staff are looking at it");
        }
        if (evidenceSince(request, userId, request.getReturnRequestedAt()) == 0) {
            throw ApiException.badRequest("Add a photo or video of the returned item as you opened it first");
        }
        request.setReturnDisputedAt(Instant.now());
        request.setReturnDisputeNote(note.strip());
        events.publishEvent(new ExchangeEvent(request, ExchangeEventType.RETURN_DISPUTED, userId));
        events.publishEvent(new StaffAlertEvent("RETURN", request.getId(),
                "Return disputed by the seller: " + request.getItem().getTitle()));
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * Refunds returns the giver neither confirmed nor disputed within the return window after the
     * receiver sent them back. Run with {@link #completeUnanswered}.
     */
    @Transactional
    public int refundUnconfirmedReturns(Instant now) {
        Instant deadline = now.minus(properties.returnConfirmWindow());
        int refunded = 0;
        for (ExchangeRequest candidate : exchangeRequestRepository.findUnconfirmedReturns(deadline)) {
            ExchangeRequest request = lock(candidate);
            boolean stillDue = request.getStatus() == ExchangeStatus.ACCEPTED && request.getReturnDisputedAt() == null
                    && request.getReturnSentAt() != null && !request.getReturnSentAt().isAfter(deadline);
            if (stillDue) {
                cancelDeal(request, ExchangeEventType.RETURNED, null);
                refunded++;
            }
        }
        return refunded;
    }

    private void requireReturnInProgress(ExchangeRequest request) {
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.getReturnRequestedAt() == null) {
            throw ApiException.conflict("The receiver has not chosen to return this item");
        }
    }

    /** Stored times are whole seconds (rounded), so a file added in the same second still counts. */
    private long evidenceSince(ExchangeRequest request, Long userId, Instant since) {
        return evidenceRepository.countByExchangeRequestIdAndUploadedByIdAndCreatedAtGreaterThanEqual(
                request.getId(), userId, since.minusSeconds(1));
    }

    /**
     * Completes deals whose receiver did not answer within the confirmation window (app.exchanges.confirm-window) after the giver
     * marked them as delivered, and never objected. Run periodically by {@code ExchangeAutoCompleteJob}.
     */
    @Transactional
    public int completeUnanswered(Instant now) {
        // Candidates by the shorter window; each deal is then checked against its own window
        Instant latestDeadline = now.minus(min(properties.confirmWindow(), properties.shippingConfirmWindow()));
        int completed = 0;
        for (ExchangeRequest candidate : exchangeRequestRepository.findUnansweredDeliveries(latestDeadline)) {
            ExchangeRequest request = lock(candidate);
            Instant deadline = now.minus(properties.confirmWindowFor(request.isShipping()));
            boolean stillDue = request.getStatus() == ExchangeStatus.ACCEPTED && !request.isReceiverObjected()
                    && request.getDeliveredAt() != null && !request.getDeliveredAt().isAfter(deadline);
            if (stillDue) {
                finish(request, null);
                completed++;
            }
        }
        return completed;
    }

    /**
     * Cancels SHIPPING deals the buyer paid for but the seller did not ship within the ship window;
     * the payment then waits for a refund to the buyer. Run with {@link #completeUnanswered}.
     */
    @Transactional
    public int cancelUnshipped(Instant now) {
        Instant deadline = now.minus(properties.shipWindow());
        int cancelled = 0;
        for (ExchangeRequest candidate : exchangeRequestRepository.findUnshipped(deadline)) {
            ExchangeRequest request = lock(candidate);
            // A sale counts from the payment, a gift (nothing to pay) from the acceptance
            Instant from = request.isPaidDeal() ? request.getPaidAt() : request.getAcceptedAt();
            boolean stillDue = request.getStatus() == ExchangeStatus.ACCEPTED && request.getShippedAt() == null
                    && from != null && !from.isAfter(deadline);
            if (stillDue) {
                cancelDeal(request, ExchangeEventType.SHIP_OVERDUE, null);
                cancelled++;
            }
        }
        return cancelled;
    }

    /**
     * Cancels deals that had to be paid online first but were not paid by their deadline; the item
     * is available again and the buyer gets a strike. Run with {@link #completeUnanswered}.
     */
    @Transactional
    public int cancelUnpaid(Instant now) {
        int cancelled = 0;
        for (ExchangeRequest candidate : exchangeRequestRepository.findUnpaid(now)) {
            ExchangeRequest request = lock(candidate);
            boolean stillDue = request.getStatus() == ExchangeStatus.ACCEPTED && request.getPaidAt() == null
                    && request.getPayBy() != null && !request.getPayBy().isAfter(now);
            if (stillDue) {
                cancelDeal(request, ExchangeEventType.PAYMENT_OVERDUE, null);
                cancelled++;
            }
        }
        return cancelled;
    }

    /**
     * Accepted meetup deals nobody moved forward (no hand-over, no objection) are first reminded,
     * then cancelled so the item is not reserved forever. Nobody gets a strike: it is unclear whose
     * fault it was; a side that was let down reports a problem instead.
     */
    @Transactional
    public int handleStale(Instant now) {
        int changed = 0;
        for (ExchangeRequest candidate : exchangeRequestRepository.findStale(now.minus(properties.staleAfter()))) {
            ExchangeRequest request = lock(candidate);
            boolean stale = request.getStatus() == ExchangeStatus.ACCEPTED && !request.isShipping()
                    && request.getDeliveredAt() == null && !request.isReceiverObjected();
            if (!stale) {
                continue;
            }
            if (request.getStaleRemindedAt() == null) {
                request.setStaleRemindedAt(now);
                events.publishEvent(new ExchangeEvent(request, ExchangeEventType.STALE_REMINDER, null));
                changed++;
            } else if (!request.getStaleRemindedAt().isAfter(now.minus(properties.staleGrace()))) {
                cancelDeal(request, ExchangeEventType.STALE_CANCELLED, null);
                changed++;
            }
        }
        return changed;
    }

    /**
     * Staff end an accepted deal that the two sides cannot settle (a reported problem): refund the
     * buyer (the deal is cancelled) or release the money to the seller (the deal is completed). Staff
     * never decide a deal they take part in.
     */
    @Transactional
    public ExchangeRequestResponse decideByStaff(Long staffId, Long requestId, StaffDealDecisionRequest.Outcome outcome,
            String reason) {
        ExchangeRequest request = lock(load(requestId));
        if (request.isParticipant(staffId)) {
            throw ApiException.forbidden("You cannot decide a deal you take part in");
        }
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (outcome == StaffDealDecisionRequest.Outcome.REFUND_BUYER) {
            cancelDeal(request, ExchangeEventType.STAFF_CANCELLED, staffId);
        } else {
            finish(request, staffId, ExchangeEventType.STAFF_COMPLETED);
        }
        auditService.record(staffId, outcome == StaffDealDecisionRequest.Outcome.REFUND_BUYER
                        ? AuditAction.DEAL_CANCELLED_BY_STAFF : AuditAction.DEAL_COMPLETED_BY_STAFF,
                "EXCHANGE", requestId, reason.strip());
        return ExchangeRequestResponse.from(request, staffId);
    }

    /** A participant reported a problem to the team: the deal must not complete by itself meanwhile. */
    @Transactional
    public void holdForProblem(Long requestId) {
        ExchangeRequest request = lock(load(requestId));
        if (request.getStatus() == ExchangeStatus.ACCEPTED) {
            request.setReceiverObjected(true);
        }
    }

    /** Marks an accepted deal as completed and both items as traded. */
    private void finish(ExchangeRequest request, Long actorId) {
        finish(request, actorId, ExchangeEventType.COMPLETED);
    }

    private void finish(ExchangeRequest request, Long actorId, ExchangeEventType type) {
        requireStatus(request, ExchangeStatus.ACCEPTED);
        request.setCompletedAt(Instant.now());
        transition(request, ExchangeStatus.COMPLETED, type, actorId);
        markTraded(request.getItem());
        if (request.getOfferedItem() != null) {
            markTraded(request.getOfferedItem());
        }
    }

    /**
     * Cancels pending requests that offer this item, because it can no longer be given
     * (it was traded). The owners of the wanted items are notified.
     */
    @Transactional
    public void cancelOpenOffersOf(Item item) {
        exchangeRequestRepository.findByOfferedItemIdAndStatus(item.getId(), ExchangeStatus.PENDING)
                .forEach(request -> transition(request, ExchangeStatus.CANCELLED, ExchangeEventType.AUTO_CANCELLED, null));
    }

    /**
     * Ends every open deal around an item that left the marketplace (removed by a moderator or
     * deleted by its owner) and notifies the people involved. Partner items that were reserved
     * for those deals become available again. The caller sets the item's own new status.
     */
    @Transactional
    public void closeAllFor(Item item) {
        entityManager.refresh(item, LockModeType.PESSIMISTIC_WRITE);
        for (ExchangeRequest request : exchangeRequestRepository.findByItemIdAndStatusIn(item.getId(), ACTIVE)) {
            if (request.getStatus() == ExchangeStatus.ACCEPTED && request.getOfferedItem() != null) {
                request.getOfferedItem().setStatus(ItemStatus.AVAILABLE);
            }
            transition(request, ExchangeStatus.CANCELLED, ExchangeEventType.ITEM_REMOVED, null);
        }
        for (ExchangeRequest request : exchangeRequestRepository.findByOfferedItemIdAndStatusIn(item.getId(), ACTIVE)) {
            if (request.getStatus() == ExchangeStatus.ACCEPTED) {
                request.getItem().setStatus(ItemStatus.AVAILABLE);
            }
            transition(request, ExchangeStatus.CANCELLED, ExchangeEventType.AUTO_CANCELLED, null);
        }
    }

    /** Only the two participants can see a request; for anyone else it does not exist. */
    @Transactional(readOnly = true)
    public ExchangeRequestResponse get(Long userId, Long requestId) {
        return ExchangeRequestResponse.from(loadAsParticipant(userId, requestId), userId);
    }

    @Transactional(readOnly = true)
    public PageResponse<ExchangeRequestResponse> listSent(Long userId, ExchangeStatus status, Integer page, Integer size) {
        return PageResponse.of(
                exchangeRequestRepository.findSent(userId, status, PageQuery.of(page, size, NEWEST_FIRST)),
                request -> ExchangeRequestResponse.from(request, userId));
    }

    @Transactional(readOnly = true)
    public PageResponse<ExchangeRequestResponse> listReceived(Long userId, ExchangeStatus status, Integer page,
            Integer size) {
        return PageResponse.of(
                exchangeRequestRepository.findReceived(userId, status, PageQuery.of(page, size, NEWEST_FIRST)),
                request -> ExchangeRequestResponse.from(request, userId));
    }

    /** Only EXCHANGE listings take an item in return, and it must be one of the requester's available items. */
    private Item resolveOfferedItem(Long userId, Item wanted, Long offeredItemId) {
        if (wanted.getItemType() != ItemType.EXCHANGE) {
            if (offeredItemId != null) {
                throw ApiException.badRequest("Only EXCHANGE listings accept an item in return");
            }
            return null;
        }
        if (offeredItemId == null) {
            // Not every swap is listed: the requester may describe what they offer and talk it over in chat
            return null;
        }
        Item offered = itemRepository.findWithDetailsById(offeredItemId)
                .orElseThrow(() -> ApiException.notFound("Offered item not found"));
        if (!offered.isOwnedBy(userId)) {
            throw ApiException.forbidden("You can only offer your own items");
        }
        if (offered.getStatus() != ItemStatus.AVAILABLE) {
            throw ApiException.conflict("The offered item is not available");
        }
        return offered;
    }

    /** Marks an item as traded and closes every open request that still involves it. */
    private void markTraded(Item item) {
        item.setStatus(ItemStatus.COMPLETED);
        exchangeRequestRepository.findByItemIdAndStatus(item.getId(), ExchangeStatus.PENDING)
                .forEach(other -> transition(other, ExchangeStatus.REJECTED, ExchangeEventType.AUTO_REJECTED, null));
        cancelOpenOffersOf(item);
    }

    /** The only place a request changes status, so every change is announced as an event. */
    private void transition(ExchangeRequest request, ExchangeStatus status, ExchangeEventType type, Long actorId) {
        request.setStatus(status);
        events.publishEvent(new ExchangeEvent(request, type, actorId));
    }

    private ExchangeRequest load(Long requestId) {
        return exchangeRequestRepository.findWithDetailsById(requestId)
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
    }

    private ExchangeRequest loadAsParticipant(Long userId, Long requestId) {
        ExchangeRequest request = load(requestId);
        if (!request.isParticipant(userId)) {
            throw ApiException.notFound("Exchange request not found");
        }
        return request;
    }

    private ExchangeRequest loadAsOwner(Long userId, Long requestId) {
        ExchangeRequest request = loadAsParticipant(userId, requestId);
        if (!request.isOwner(userId)) {
            throw ApiException.forbidden("Only the item owner can do this");
        }
        return request;
    }

    private ExchangeRequest lockAsOwner(Long userId, Long requestId) {
        return lock(loadAsOwner(userId, requestId));
    }

    private ExchangeRequest lockAsRequester(Long userId, Long requestId) {
        ExchangeRequest request = loadAsParticipant(userId, requestId);
        if (!request.isRequester(userId)) {
            throw ApiException.forbidden("Only the person receiving the item can do this");
        }
        return lock(request);
    }

    /**
     * Locks the item rows of a request (SELECT ... FOR UPDATE) before changing it, then reloads the
     * request. Every change to a request goes through here, so actions on the same item run one
     * after another and see each other's result: no lost updates and no deadlocks. Items are
     * always locked in id order, so two deals with crossed offers cannot wait on each other.
     */
    private ExchangeRequest lock(ExchangeRequest request) {
        Stream.of(request.getItem(), request.getOfferedItem())
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(Item::getId))
                .forEach(item -> entityManager.refresh(item, LockModeType.PESSIMISTIC_WRITE));
        entityManager.refresh(request);
        return request;
    }

    private static void requireStatus(ExchangeRequest request, ExchangeStatus expected) {
        if (request.getStatus() != expected) {
            throw ApiException.conflict("Request must be " + expected + " but is " + request.getStatus());
        }
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
