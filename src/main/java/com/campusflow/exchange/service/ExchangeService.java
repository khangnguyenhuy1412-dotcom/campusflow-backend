package com.campusflow.exchange.service;

import com.campusflow.block.service.BlockService;
import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.common.util.Hashing;
import com.campusflow.exchange.dto.CreateExchangeRequest;
import com.campusflow.exchange.dto.ExchangeRequestResponse;
import com.campusflow.exchange.dto.HandoverCodeResponse;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.event.ExchangeEvent;
import com.campusflow.exchange.event.ExchangeEventType;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.entity.ItemType;
import com.campusflow.item.repository.ItemRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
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
    /** No 0/O or 1/I, so the code is easy to read out and type at a meetup. */
    private static final String HANDOVER_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int HANDOVER_CODE_LENGTH = 8;
    private static final Duration HANDOVER_CODE_TTL = Duration.ofMinutes(10);
    private static final int MAX_HANDOVER_ATTEMPTS = 5;
    private static final String HANDOVER_QR_PREFIX = "campusflow:handover:";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ExchangeRequestRepository exchangeRequestRepository;
    private final ItemRepository itemRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher events;
    private final EntityManager entityManager;
    private final BlockService blockService;
    private final QrCodeGenerator qrCodeGenerator;
    private final PriceOfferRepository priceOfferRepository;
    private final com.campusflow.payment.service.EscrowService escrow;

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
        if (exchangeRequestRepository.existsByItemIdAndRequesterIdAndStatusIn(item.getId(), userId, ACTIVE)) {
            throw ApiException.conflict("You already have an open request for this item");
        }

        Item offeredItem = resolveOfferedItem(userId, item, request.offeredItemId());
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
        transition(request, ExchangeStatus.ACCEPTED, ExchangeEventType.ACCEPTED, actorId);
        exchangeRequestRepository.findByItemIdAndStatus(item.getId(), ExchangeStatus.PENDING).stream()
                .filter(other -> !other.getId().equals(request.getId()))
                .forEach(other -> transition(other, ExchangeStatus.REJECTED, ExchangeEventType.AUTO_REJECTED, null));
        return ExchangeRequestResponse.from(request, actorId);
    }

    /** Only priced SALE listings can be negotiated. */
    private static void requireNegotiable(Item item) {
        if (item.getItemType() != ItemType.SALE || item.getPrice() == null || item.getPrice().signum() <= 0) {
            throw ApiException.badRequest("Only priced listings can be negotiated");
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
        if (request.getStatus() == ExchangeStatus.ACCEPTED) {
            if (request.getItem().getItemType()==ItemType.SALE && escrow.reviewCancellation(request,userId))
                return ExchangeRequestResponse.from(request,userId);
            request.getItem().setStatus(ItemStatus.AVAILABLE);
            if (request.getOfferedItem() != null) {
                request.getOfferedItem().setStatus(ItemStatus.AVAILABLE);
            }
        }
        transition(request, ExchangeStatus.CANCELLED, ExchangeEventType.CANCELLED, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    /** Owner confirms the hand-over. Both items are marked as completed and can be reviewed. */
    @Transactional
    public ExchangeRequestResponse complete(Long userId, Long requestId) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.getItem().getItemType()==ItemType.SALE && escrow.reportDelivery(request,userId))
            return ExchangeRequestResponse.from(request,userId);
        finish(request, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    /**
     * Owner (giver) creates a short-lived code for the meetup. A new code replaces the previous one
     * and resets the attempt counter.
     */
    @Transactional
    public HandoverCodeResponse issueHandoverCode(Long userId, Long requestId) {
        ExchangeRequest request = lockAsOwner(userId, requestId);
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.getItem().getItemType()==ItemType.SALE) escrow.guardReview(requestId);
        StringBuilder code = new StringBuilder(HANDOVER_CODE_LENGTH);
        for (int i = 0; i < HANDOVER_CODE_LENGTH; i++) {
            code.append(HANDOVER_ALPHABET.charAt(SECURE_RANDOM.nextInt(HANDOVER_ALPHABET.length())));
        }
        Instant expiresAt = Instant.now().plus(HANDOVER_CODE_TTL);
        request.setHandoverCodeHash(Hashing.sha256Hex(code.toString()));
        request.setHandoverCodeExpiresAt(expiresAt);
        request.setHandoverAttempts(0);

        String payload = HANDOVER_QR_PREFIX + request.getId() + ":" + code;
        return new HandoverCodeResponse(code.toString(), payload, qrCodeGenerator.toPngDataUrl(payload), expiresAt);
    }

    /**
     * Requester (receiver) confirms the hand-over with the giver's code, which completes the deal
     * as "verified at a meetup". Wrong codes are counted even though an error is returned.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public ExchangeRequestResponse confirmHandover(Long userId, Long requestId, String submitted) {
        ExchangeRequest request = lock(loadAsParticipant(userId, requestId));
        if (!request.isRequester(userId)) {
            throw ApiException.forbidden("Only the receiver confirms the hand-over, using the giver's code");
        }
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.getHandoverCodeHash() == null || request.getHandoverCodeExpiresAt().isBefore(Instant.now())
                || request.getHandoverAttempts() >= MAX_HANDOVER_ATTEMPTS) {
            throw ApiException.badRequest("The code is invalid or expired. Ask the giver to show a new one");
        }
        String code = submitted.strip().toUpperCase(Locale.ROOT);
        String qrPrefix = (HANDOVER_QR_PREFIX + request.getId() + ":").toUpperCase(Locale.ROOT);
        if (code.startsWith(qrPrefix)) {
            code = code.substring(qrPrefix.length());
        }
        if (!Hashing.matches(request.getHandoverCodeHash(), Hashing.sha256Hex(code))) {
            request.setHandoverAttempts(request.getHandoverAttempts() + 1);
            throw ApiException.badRequest("Wrong code, "
                    + Math.max(0, MAX_HANDOVER_ATTEMPTS - request.getHandoverAttempts()) + " attempt(s) left");
        }
        if (request.getItem().getItemType()==ItemType.SALE) escrow.beforeCode(request.getId());
        request.setHandoverCodeHash(null);
        request.setHandoverCodeExpiresAt(null);
        request.setHandoverVerified(true);
        finish(request, userId);
        return ExchangeRequestResponse.from(request, userId);
    }

    /** Marks an accepted deal as completed and both items as traded. */
    // Preserve the same item -> exchange lock order as cancellation and handover.
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public ExchangeRequest lockForCase(long id) {
        return lock(load(id));
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void finishReview(ExchangeRequest request, Long admin, boolean refund) {
        requireStatus(request, ExchangeStatus.ACCEPTED);
        if (request.getItem().getItemType()!=ItemType.SALE || request.isHandoverVerified())
            throw ApiException.conflict("Không thể xử lý bàn giao này.");
        request.setHandoverCodeHash(null);
        request.setHandoverCodeExpiresAt(null);
        if (refund) {
            request.getItem().setStatus(ItemStatus.AVAILABLE);
            transition(request, ExchangeStatus.CANCELLED, ExchangeEventType.CANCELLED, admin);
        } else {
            finish(request,admin); // administrative decision, never a verified meetup
        }
    }

    private void finish(ExchangeRequest request, Long actorId) {
        requireStatus(request, ExchangeStatus.ACCEPTED);
        request.setCompletedAt(java.time.Instant.now());
        transition(request, ExchangeStatus.COMPLETED, ExchangeEventType.COMPLETED, actorId);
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
            throw ApiException.badRequest("Choose one of your items to offer in exchange");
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
        if (request.getItem().getItemType()==ItemType.SALE) entityManager.refresh(request, LockModeType.PESSIMISTIC_WRITE);
        else entityManager.refresh(request);
        return request;
    }

    private static void requireStatus(ExchangeRequest request, ExchangeStatus expected) {
        if (request.getStatus() != expected) {
            throw ApiException.conflict("Request must be " + expected + " but is " + request.getStatus());
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
