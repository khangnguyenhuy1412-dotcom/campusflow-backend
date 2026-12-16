package com.campusflow.dispute.controller;

import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.dispute.dto.DisputeDtos.DealChatMessage;
import com.campusflow.dispute.dto.DisputeDtos.DisputeResponse;
import com.campusflow.dispute.dto.DisputeDtos.EvidenceResponse;
import com.campusflow.dispute.dto.DisputeDtos.OpenDisputeRequest;
import com.campusflow.dispute.dto.DisputeDtos.ResolveDisputeRequest;
import com.campusflow.dispute.dto.DisputeDtos.SellerResponseRequest;
import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.service.DisputeService;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import com.campusflow.support.dto.TicketResponse;
import com.campusflow.support.service.SupportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Evidence (photos/videos with timestamp + SHA-256) and complaints about completed deals. */
@Tag(name = "Disputes", description = "Complaints after a deal (e.g. counterfeit) with evidence from both sides")
@RestController
@RequiredArgsConstructor
public class DisputeController {

    private final DisputeService disputeService;
    private final SupportService supportService;

    @Operation(summary = "Attach a packing/hand-over/unboxing photo or video to a deal (either side, max 5 each)")
    @RateLimit(policy = RateLimitPolicy.UPLOAD, key = RateLimit.Key.USER)
    @PostMapping(path = "/api/exchange-requests/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public EvidenceResponse addDealEvidence(@CurrentUserId Long userId, @PathVariable Long id,
            @RequestParam("file") MultipartFile file, @RequestParam(value = "caption", required = false) String caption) {
        return disputeService.addDealEvidence(userId, id, file, caption);
    }

    @Operation(summary = "Evidence of a deal, oldest first, with uploader, server time and SHA-256")
    @GetMapping("/api/exchange-requests/{id}/evidence")
    public List<EvidenceResponse> dealEvidence(@CurrentUserId Long userId, @PathVariable Long id) {
        return disputeService.dealEvidence(userId, id);
    }

    @Operation(summary = "Buyer complains about a completed deal (within 3 days of the hand-over)")
    @RateLimit(policy = RateLimitPolicy.REPORT, key = RateLimit.Key.USER)
    @PostMapping("/api/exchange-requests/{id}/dispute")
    @ResponseStatus(HttpStatus.CREATED)
    public DisputeResponse open(@CurrentUserId Long userId, @PathVariable Long id, @Valid @RequestBody OpenDisputeRequest request) {
        return disputeService.open(userId, id, request);
    }

    @Operation(summary = "The complaint about a deal, if any (204 when none)")
    @GetMapping("/api/exchange-requests/{id}/dispute")
    public ResponseEntity<DisputeResponse> get(@CurrentUserId Long userId, @PathVariable Long id) {
        return disputeService.forDeal(userId, id).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @Operation(summary = "Seller answers the complaint once")
    @PostMapping("/api/exchange-requests/{id}/dispute/response")
    public DisputeResponse respond(@CurrentUserId Long userId, @PathVariable Long id, @Valid @RequestBody SellerResponseRequest request) {
        return disputeService.respond(userId, id, request.response());
    }

    @Operation(summary = "Reporter attaches a photo or video to their open report (max 3)")
    @RateLimit(policy = RateLimitPolicy.UPLOAD, key = RateLimit.Key.USER)
    @PostMapping(path = "/api/reports/{id}/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public EvidenceResponse addReportEvidence(@CurrentUserId Long userId, @PathVariable Long id,
            @RequestParam("file") MultipartFile file, @RequestParam(value = "caption", required = false) String caption) {
        return disputeService.addReportEvidence(userId, id, file, caption);
    }

    @Operation(summary = "Moderators: evidence attached to a report")
    @GetMapping("/api/moderation/reports/{id}/evidence")
    public List<EvidenceResponse> reportEvidence(@PathVariable Long id) {
        return disputeService.reportEvidence(id);
    }

    @Operation(summary = "Moderators: photos and videos of a deal someone raised (problem report, return dispute or complaint)")
    @GetMapping("/api/moderation/exchanges/{id}/evidence")
    public List<EvidenceResponse> dealEvidenceForCase(@PathVariable Long id) {
        return disputeService.dealEvidenceForCase(id);
    }

    @Operation(summary = "Moderators: complaints, open ones first")
    @GetMapping("/api/moderation/disputes")
    public PageResponse<DisputeResponse> queue(@RequestParam(required = false) DisputeStatus status,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return disputeService.queue(status, page, size);
    }

    @Operation(summary = "Moderators: one complaint with both sides' evidence")
    @GetMapping("/api/moderation/disputes/{id}")
    public DisputeResponse detail(@PathVariable Long id) {
        return disputeService.getForStaff(id);
    }

    @Operation(summary = "Moderators: the buyer-seller chat about this deal (read-only, written to the audit log)")
    @GetMapping("/api/moderation/disputes/{id}/chat")
    public List<DealChatMessage> dealChat(@CurrentUserId Long staffId, @PathVariable Long id) {
        return disputeService.dealChat(staffId, id);
    }

    @Operation(summary = "Moderators: support conversations about this complaint (usually one per side)")
    @GetMapping("/api/moderation/disputes/{id}/tickets")
    public List<TicketResponse> tickets(@PathVariable Long id) {
        disputeService.getForStaff(id);
        return supportService.ticketsForDispute(id);
    }

    @Operation(summary = "Moderators: decide for the buyer or the seller")
    @PostMapping("/api/moderation/disputes/{id}/resolve")
    public DisputeResponse resolve(@CurrentUserId Long staffId, @PathVariable Long id, @Valid @RequestBody ResolveDisputeRequest request) {
        return disputeService.resolve(staffId, id, request.buyerWins(), request.note());
    }
}
