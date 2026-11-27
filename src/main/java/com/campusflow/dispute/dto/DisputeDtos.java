package com.campusflow.dispute.dto;

import com.campusflow.dispute.entity.Dispute;
import com.campusflow.dispute.entity.DisputeReason;
import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.entity.EvidenceFile;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.storage.AttachmentType;
import com.campusflow.user.dto.UserSummaryResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Requests and responses of complaints and evidence. */
public final class DisputeDtos {

    private DisputeDtos() {
    }

    public record OpenDisputeRequest(@NotNull DisputeReason reason, @NotBlank @Size(min = 10, max = 2000) String description) {
    }

    public record SellerResponseRequest(@NotBlank @Size(min = 5, max = 2000) String response) {
    }

    /**
     * One message of the buyer-seller chat about the disputed deal, shown read-only to staff.
     * @param party BUYER or SELLER
     */
    public record DealChatMessage(Long id, String party, String senderName, String content, String attachmentUrl,
            AttachmentType attachmentType, Instant createdAt) {
    }

    public record ResolveDisputeRequest(@NotNull Boolean buyerWins, @Size(max = 1000) String note) {
    }

    /**
     * @param party           BUYER or SELLER for deal evidence, REPORTER for report evidence
     * @param beforeDispute   true when uploaded before the complaint was opened (stronger evidence)
     */
    public record EvidenceResponse(Long id, String party, Long uploadedById, String uploadedByName, String url,
            AttachmentType type, String sha256, long sizeBytes, String caption, Instant createdAt, Boolean beforeDispute) {

        public static EvidenceResponse from(EvidenceFile file, ExchangeRequest exchange, Instant disputeOpenedAt) {
            String party = exchange == null ? "REPORTER"
                    : exchange.isOwner(file.getUploadedBy().getId()) ? "SELLER" : "BUYER";
            return new EvidenceResponse(file.getId(), party, file.getUploadedBy().getId(), file.getUploadedBy().getFullName(),
                    file.getUrl(), file.getType(), file.getSha256(), file.getSizeBytes(), file.getCaption(), file.getCreatedAt(),
                    disputeOpenedAt == null ? null : file.getCreatedAt().isBefore(disputeOpenedAt));
        }
    }

    public record DisputeResponse(Long id, Long exchangeRequestId, ItemSummaryResponse item, UserSummaryResponse buyer,
            UserSummaryResponse seller, DisputeReason reason, String description, DisputeStatus status, String sellerResponse,
            Instant sellerRespondedAt, String resolutionNote, Instant resolvedAt, Instant createdAt, Instant completedAt,
            List<EvidenceResponse> evidence) {

        public static DisputeResponse from(Dispute dispute, List<EvidenceResponse> evidence) {
            ExchangeRequest exchange = dispute.getExchangeRequest();
            return new DisputeResponse(dispute.getId(), exchange.getId(), ItemSummaryResponse.from(exchange.getItem()),
                    UserSummaryResponse.from(exchange.getRequester()), UserSummaryResponse.from(exchange.getOwner()),
                    dispute.getReason(), dispute.getDescription(), dispute.getStatus(), dispute.getSellerResponse(),
                    dispute.getSellerRespondedAt(), dispute.getResolutionNote(), dispute.getResolvedAt(), dispute.getCreatedAt(),
                    exchange.getCompletedAt(), evidence);
        }
    }
}
