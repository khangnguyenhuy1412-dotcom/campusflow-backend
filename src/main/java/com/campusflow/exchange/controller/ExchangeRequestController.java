package com.campusflow.exchange.controller;

import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.exchange.dto.CreateExchangeRequest;
import com.campusflow.exchange.dto.MarkShippedRequest;
import com.campusflow.exchange.dto.ReturnDisputeRequest;
import com.campusflow.exchange.dto.ReturnRequest;
import com.campusflow.exchange.dto.ReturnSentRequest;
import com.campusflow.exchange.dto.ExchangeRequestResponse;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import com.campusflow.exchange.dto.PriceOfferRequest;
import com.campusflow.exchange.dto.PriceOfferResponse;
import java.util.List;

/** All endpoints need login; writes also need a verified student email (see SecurityConfig). */
@Tag(name = "Exchange requests", description = "Request, accept, reject, cancel and complete exchanges")
@RestController
@RequestMapping("/api/exchange-requests")
@RequiredArgsConstructor
public class ExchangeRequestController {

    private final ExchangeService exchangeService;

    @Operation(summary = "Request an item (EXCHANGE listings need an offered item)")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExchangeRequestResponse create(@CurrentUserId Long userId, @Valid @RequestBody CreateExchangeRequest request) {
        return exchangeService.create(userId, request);
    }

    @Operation(summary = "Requests you sent")
    @GetMapping("/sent")
    public PageResponse<ExchangeRequestResponse> sent(@CurrentUserId Long userId,
            @RequestParam(required = false) ExchangeStatus status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return exchangeService.listSent(userId, status, page, size);
    }

    @Operation(summary = "Requests for your items")
    @GetMapping("/received")
    public PageResponse<ExchangeRequestResponse> received(@CurrentUserId Long userId,
            @RequestParam(required = false) ExchangeStatus status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return exchangeService.listReceived(userId, status, page, size);
    }

    @Operation(summary = "Request details (participants only)")
    @GetMapping("/{id}")
    public ExchangeRequestResponse get(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.get(userId, id);
    }

    @Operation(summary = "Owner accepts; both items are reserved and contacts shared")
    @PostMapping("/{id}/accept")
    public ExchangeRequestResponse accept(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.accept(userId, id);
    }

    @Operation(summary = "Seller sent the item (after the buyer paid) and enters the carrier and tracking code")
    @PostMapping("/{id}/shipped")
    public ExchangeRequestResponse shipped(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody MarkShippedRequest request) {
        return exchangeService.markShipped(userId, id, request.carrier(), request.trackingCode());
    }

    @Operation(summary = "Owner rejects a pending request")
    @PostMapping("/{id}/reject")
    public ExchangeRequestResponse reject(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.reject(userId, id);
    }

    @Operation(summary = "Propose a new price when it is your turn in a SALE negotiation (at most 10 proposals)")
    @RateLimit(policy = RateLimitPolicy.CREATE_CONTENT, key = RateLimit.Key.USER)
    @PostMapping("/{id}/counter-offer")
    public ExchangeRequestResponse counterOffer(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody PriceOfferRequest request) {
        return exchangeService.counterOffer(userId, id, request.amount());
    }

    @Operation(summary = "Buyer accepts the seller's counter-offer; the deal is accepted at that price")
    @PostMapping("/{id}/accept-offer")
    public ExchangeRequestResponse acceptCounterOffer(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.acceptCounterOffer(userId, id);
    }

    @Operation(summary = "Price proposals of a deal, oldest first")
    @GetMapping("/{id}/offers")
    public List<PriceOfferResponse> offers(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.priceHistory(userId, id);
    }

    @Operation(summary = "Cancel: requester (pending/accepted) or owner (accepted)")
    @PostMapping("/{id}/cancel")
    public ExchangeRequestResponse cancel(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.cancel(userId, id);
    }

    @Operation(summary = "Giver (owner) says the item was handed over; the receiver then confirms or objects")
    @PostMapping("/{id}/delivered")
    public ExchangeRequestResponse delivered(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.markDelivered(userId, id);
    }

    @Operation(summary = "Receiver confirms they got the item; completes the deal (and releases a held payment)")
    @PostMapping("/{id}/received")
    public ExchangeRequestResponse received(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.confirmReceived(userId, id);
    }

    @Operation(summary = "Receiver says they did not get the item; stops the automatic completion")
    @PostMapping("/{id}/not-received")
    public ExchangeRequestResponse notReceived(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.reportNotReceived(userId, id);
    }

    @Operation(summary = "Receiver sends the item back instead of accepting it (pays the postage); stops the automatic completion")
    @PostMapping("/{id}/return")
    public ExchangeRequestResponse requestReturn(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReturnRequest request) {
        return exchangeService.requestReturn(userId, id, request.reason(), request.note());
    }

    @Operation(summary = "Receiver sent the item back: carrier and waybill for a parcel (after adding a packing photo)")
    @PostMapping("/{id}/return/sent")
    public ExchangeRequestResponse returnSent(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody(required = false) ReturnSentRequest request) {
        ReturnSentRequest body = request == null ? new ReturnSentRequest(null, null) : request;
        return exchangeService.markReturnSent(userId, id, body.carrier(), body.trackingCode());
    }

    @Operation(summary = "Giver says the returned item came back wrong (after adding a photo of the opened parcel); staff decide")
    @PostMapping("/{id}/return/dispute")
    public ExchangeRequestResponse returnDispute(@CurrentUserId Long userId, @PathVariable Long id,
            @Valid @RequestBody ReturnDisputeRequest request) {
        return exchangeService.disputeReturn(userId, id, request.note());
    }

    @Operation(summary = "Giver got the returned item back as it left; the receiver is refunded")
    @PostMapping("/{id}/return/received")
    public ExchangeRequestResponse returnReceived(@CurrentUserId Long userId, @PathVariable Long id) {
        return exchangeService.confirmReturnReceived(userId, id);
    }
}
