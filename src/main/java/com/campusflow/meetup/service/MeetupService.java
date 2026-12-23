package com.campusflow.meetup.service;

import com.campusflow.audit.entity.AuditAction;
import com.campusflow.audit.service.AuditService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeRequest;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.entity.OfferParty;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.meetup.dto.MeetupDtos.MeetupResponse;
import com.campusflow.meetup.dto.MeetupDtos.ProposeMeetupRequest;
import com.campusflow.meetup.dto.MeetupDtos.SpotRequest;
import com.campusflow.meetup.dto.MeetupDtos.SpotResponse;
import com.campusflow.meetup.entity.Meetup;
import com.campusflow.meetup.entity.MeetupSpot;
import com.campusflow.meetup.entity.MeetupStatus;
import com.campusflow.meetup.repository.MeetupRepository;
import com.campusflow.meetup.repository.MeetupSpotRepository;
import com.campusflow.notification.service.NotificationMessages;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.university.entity.University;
import com.campusflow.university.repository.UniversityRepository;
import com.campusflow.user.entity.User;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Meeting place and time for an accepted deal. Either side proposes, the other confirms; a new
 * proposal replaces the old one and must be confirmed again. Both are reminded before the meeting.
 */
@Slf4j
@Service
public class MeetupService {

    /** A meeting cannot be set in the next few minutes (no time to get there) or months ahead. */
    static final Duration MIN_NOTICE = Duration.ofMinutes(15);
    static final Duration MAX_AHEAD = Duration.ofDays(30);

    private final MeetupRepository meetupRepository;
    private final MeetupSpotRepository spotRepository;
    private final ExchangeRequestRepository exchangeRepository;
    private final UniversityRepository universityRepository;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final Duration remindBefore;

    public MeetupService(MeetupRepository meetupRepository, MeetupSpotRepository spotRepository,
            ExchangeRequestRepository exchangeRepository, UniversityRepository universityRepository,
            NotificationService notificationService, AuditService auditService,
            @Value("${app.meetups.remind-before}") Duration remindBefore) {
        this.meetupRepository = meetupRepository;
        this.spotRepository = spotRepository;
        this.exchangeRepository = exchangeRepository;
        this.universityRepository = universityRepository;
        this.notificationService = notificationService;
        this.auditService = auditService;
        this.remindBefore = remindBefore;
    }

    // ------------------------------------------------------------------ meetups of a deal

    @Transactional(readOnly = true)
    public Optional<MeetupResponse> get(Long userId, Long exchangeRequestId) {
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        return meetupRepository.findByExchangeRequestId(exchangeRequestId)
                .map(meetup -> MeetupResponse.from(meetup, proposedBy(meetup, exchange, userId)));
    }

    /** The campus spots of both participants' universities. */
    @Transactional(readOnly = true)
    public List<SpotResponse> spotsFor(Long userId, Long exchangeRequestId) {
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        Set<Long> universities = universitiesOf(exchange);
        return universities.isEmpty() ? List.of()
                : spotRepository.findByUniversityIdInOrderByUniversityIdAscNameAsc(universities).stream()
                        .map(SpotResponse::from).toList();
    }

    @Transactional
    public MeetupResponse propose(Long userId, Long exchangeRequestId, ProposeMeetupRequest request) {
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        if (exchange.getStatus() != ExchangeStatus.ACCEPTED) {
            throw ApiException.conflict("You can plan a meetup once the request is accepted");
        }
        Instant now = Instant.now();
        if (request.meetAt().isBefore(now.plus(MIN_NOTICE)) || request.meetAt().isAfter(now.plus(MAX_AHEAD))) {
            throw ApiException.badRequest("Pick a time between 15 minutes and 30 days from now");
        }
        MeetupSpot spot = null;
        String customPlace = request.customPlace() == null || request.customPlace().isBlank() ? null : request.customPlace().strip();
        if (request.spotId() != null) {
            spot = spotRepository.findById(request.spotId())
                    .filter(found -> universitiesOf(exchange).contains(found.getUniversity().getId()))
                    .orElseThrow(() -> ApiException.badRequest("Choose a meetup spot of your universities"));
            customPlace = null;
        } else if (customPlace == null) {
            throw ApiException.badRequest("Choose a meetup spot or describe the place");
        }

        OfferParty party = exchange.isOwner(userId) ? OfferParty.OWNER : OfferParty.REQUESTER;
        Meetup meetup = meetupRepository.findByExchangeRequestId(exchangeRequestId)
                .orElseGet(() -> Meetup.builder().exchangeRequest(exchange).build());
        meetup.setSpot(spot);
        meetup.setCustomPlace(customPlace);
        meetup.setMeetAt(request.meetAt());
        meetup.setProposedBy(party);
        meetup.setStatus(MeetupStatus.PROPOSED);
        meetup.setReminderSent(false);
        Meetup saved = meetupRepository.save(meetup);
        notificationService.create(NotificationMessages.forMeetupProposed(saved, actor(exchange, userId), other(exchange, userId)));
        return MeetupResponse.from(saved, true);
    }

    /** The side that did not make the proposal agrees to it. */
    @Transactional
    public MeetupResponse confirm(Long userId, Long exchangeRequestId) {
        ExchangeRequest exchange = loadAsParticipant(userId, exchangeRequestId);
        if (exchange.getStatus() != ExchangeStatus.ACCEPTED) {
            throw ApiException.conflict("This deal is no longer active");
        }
        Meetup meetup = meetupRepository.findByExchangeRequestId(exchangeRequestId)
                .orElseThrow(() -> ApiException.notFound("No meetup has been proposed yet"));
        if (proposedBy(meetup, exchange, userId)) {
            throw ApiException.conflict("Wait for the other person to confirm your proposal");
        }
        if (meetup.getStatus() == MeetupStatus.CONFIRMED) {
            return MeetupResponse.from(meetup, false);
        }
        if (meetup.getMeetAt().isBefore(Instant.now())) {
            throw ApiException.conflict("This time has passed; propose a new one");
        }
        meetup.setStatus(MeetupStatus.CONFIRMED);
        notificationService.create(NotificationMessages.forMeetupConfirmed(meetup, actor(exchange, userId), other(exchange, userId)));
        return MeetupResponse.from(meetup, false);
    }

    /**
     * Every 5 minutes: remind both sides of confirmed meetups starting within the reminder window.
     * Returns nothing: ShedLock refuses to lock a method with a primitive result, and the job then never runs.
     */
    @Scheduled(fixedDelayString = "${app.meetups.reminder-check-every}", initialDelayString = "${app.meetups.reminder-check-every}")
    @SchedulerLock(name = "meetup-reminders", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1M")
    @Transactional
    public void sendDueReminders() {
        sendDueReminders(Instant.now());
    }

    @Transactional
    public int sendDueReminders(Instant now) {
        List<Meetup> due = meetupRepository.findDueForReminder(now, now.plus(remindBefore));
        for (Meetup meetup : due) {
            ExchangeRequest exchange = meetup.getExchangeRequest();
            notificationService.create(NotificationMessages.forMeetupReminder(meetup, exchange.getRequester()));
            notificationService.create(NotificationMessages.forMeetupReminder(meetup, exchange.getOwner()));
            meetup.setReminderSent(true);
        }
        if (!due.isEmpty()) {
            log.info("Sent meetup reminders for {} deals", due.size());
        }
        return due.size();
    }

    // ------------------------------------------------------------------ campus spots (admin)

    @Transactional(readOnly = true)
    public List<SpotResponse> allSpots() {
        return spotRepository.findAllByOrderByUniversityIdAscNameAsc().stream().map(SpotResponse::from).toList();
    }

    @Transactional
    public SpotResponse addSpot(Long adminId, SpotRequest request) {
        University university = universityRepository.findById(request.universityId())
                .orElseThrow(() -> ApiException.notFound("University not found"));
        String name = request.name().strip();
        if (spotRepository.existsByUniversityIdAndNameIgnoreCase(university.getId(), name)) {
            throw ApiException.conflict("This university already has a spot with this name");
        }
        MeetupSpot spot = spotRepository.save(MeetupSpot.builder().university(university).name(name)
                .description(request.description() == null || request.description().isBlank() ? null : request.description().strip())
                .build());
        auditService.record(adminId, AuditAction.MEETUP_SPOT_ADDED, "MEETUP_SPOT", spot.getId(), university.getShortName() + ": " + name);
        return SpotResponse.from(spot);
    }

    @Transactional
    public void deleteSpot(Long adminId, Long spotId) {
        MeetupSpot spot = spotRepository.findById(spotId).orElseThrow(() -> ApiException.notFound("Meetup spot not found"));
        spotRepository.delete(spot);
        auditService.record(adminId, AuditAction.MEETUP_SPOT_DELETED, "MEETUP_SPOT", spotId, spot.getName());
    }

    // ------------------------------------------------------------------ helpers

    private ExchangeRequest loadAsParticipant(Long userId, Long exchangeRequestId) {
        return exchangeRepository.findWithDetailsById(exchangeRequestId)
                .filter(found -> found.isParticipant(userId))
                .orElseThrow(() -> ApiException.notFound("Exchange request not found"));
    }

    private static boolean proposedBy(Meetup meetup, ExchangeRequest exchange, Long userId) {
        return (meetup.getProposedBy() == OfferParty.OWNER) == exchange.isOwner(userId);
    }

    private static Set<Long> universitiesOf(ExchangeRequest exchange) {
        Set<Long> ids = new LinkedHashSet<>();
        for (User user : List.of(exchange.getRequester(), exchange.getOwner())) {
            if (user.getUniversity() != null) {
                ids.add(user.getUniversity().getId());
            }
        }
        return ids;
    }

    private static User actor(ExchangeRequest exchange, Long userId) {
        return exchange.isOwner(userId) ? exchange.getOwner() : exchange.getRequester();
    }

    private static User other(ExchangeRequest exchange, Long userId) {
        return exchange.isOwner(userId) ? exchange.getRequester() : exchange.getOwner();
    }
}
