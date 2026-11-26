package com.campusflow.urgent.dto;

import com.campusflow.exchange.dto.ContactInfo;
import com.campusflow.urgent.entity.UrgentRequest;
import com.campusflow.urgent.entity.UrgentResponse;
import com.campusflow.urgent.entity.UrgentStatus;
import com.campusflow.user.dto.UserSummaryResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Requests and responses of the "Cần gấp ở trường" board. */
public final class UrgentDtos {

    private UrgentDtos() {
    }

    /** @param minutes 30, 60 or 120; anything else becomes 60 */
    public record CreateUrgentRequest(@NotBlank @Size(min = 5, max = 300) String content, Long spotId,
            @Size(max = 150) String placeNote, Integer minutes) {
    }

    public record RespondRequest(@NotBlank @Size(min = 2, max = 300) String message) {
    }

    public record UrgentResponseView(Long id, UserSummaryResponse user, String message, Instant createdAt) {

        public static UrgentResponseView from(UrgentResponse response) {
            return new UrgentResponseView(response.getId(), UserSummaryResponse.from(response.getUser()), response.getMessage(),
                    response.getCreatedAt());
        }
    }

    /**
     * @param mine        the viewer posted it
     * @param responses   all answers for the requester; only the viewer's own answer for anyone else
     * @param contact     the other person's contact details, only once the requester picked a helper and the
     *                    viewer is the requester or that helper
     */
    public record UrgentView(Long id, UserSummaryResponse user, String content, String place, String placeNote,
            UrgentStatus status, boolean expired, Instant expiresAt, Instant createdAt, long responseCount, boolean mine,
            UserSummaryResponse helper, List<UrgentResponseView> responses, ContactInfo contact) {

        public static UrgentView of(UrgentRequest request, Instant now, long responseCount, boolean mine,
                List<UrgentResponseView> responses, ContactInfo contact) {
            return new UrgentView(request.getId(), UserSummaryResponse.from(request.getUser()), request.getContent(),
                    request.getSpot() == null ? null : request.getSpot().getName(), request.getPlaceNote(), request.getStatus(),
                    request.getStatus() == UrgentStatus.OPEN && !request.getExpiresAt().isAfter(now), request.getExpiresAt(),
                    request.getCreatedAt(), responseCount, mine,
                    request.getHelper() == null ? null : UserSummaryResponse.from(request.getHelper()), responses, contact);
        }
    }
}
