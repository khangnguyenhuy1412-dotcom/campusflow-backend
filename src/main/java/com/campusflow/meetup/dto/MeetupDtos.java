package com.campusflow.meetup.dto;

import com.campusflow.exchange.entity.OfferParty;
import com.campusflow.meetup.entity.Meetup;
import com.campusflow.meetup.entity.MeetupSpot;
import com.campusflow.meetup.entity.MeetupStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** Request and response records of the meetup feature. */
public final class MeetupDtos {

    private MeetupDtos() {
    }

    /** Either a spot from the campus list or a free-text place. */
    public record ProposeMeetupRequest(Long spotId, @Size(max = 200) String customPlace, @NotNull Instant meetAt) {
    }

    public record SpotRequest(@NotNull Long universityId, @NotBlank @Size(max = 150) String name,
            @Size(max = 300) String description) {
    }

    public record SpotResponse(Long id, Long universityId, String universityShortName, String name, String description) {

        public static SpotResponse from(MeetupSpot spot) {
            return new SpotResponse(spot.getId(), spot.getUniversity().getId(), spot.getUniversity().getShortName(),
                    spot.getName(), spot.getDescription());
        }
    }

    /** @param proposedByMe true when the viewer made the current proposal (so the other side must confirm) */
    public record MeetupResponse(Long id, Long exchangeRequestId, SpotResponse spot, String customPlace, String place,
            Instant meetAt, OfferParty proposedBy, boolean proposedByMe, MeetupStatus status, Instant updatedAt) {

        public static MeetupResponse from(Meetup meetup, boolean proposedByMe) {
            return new MeetupResponse(meetup.getId(), meetup.getExchangeRequest().getId(),
                    meetup.getSpot() == null ? null : SpotResponse.from(meetup.getSpot()), meetup.getCustomPlace(),
                    meetup.placeName(), meetup.getMeetAt(), meetup.getProposedBy(), proposedByMe, meetup.getStatus(),
                    meetup.getUpdatedAt());
        }
    }
}
