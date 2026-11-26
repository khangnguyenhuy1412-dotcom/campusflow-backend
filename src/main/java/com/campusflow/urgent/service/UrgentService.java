package com.campusflow.urgent.service;

import com.campusflow.block.repository.UserBlockRepository;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.dto.ContactInfo;
import com.campusflow.meetup.dto.MeetupDtos.SpotResponse;
import com.campusflow.meetup.entity.MeetupSpot;
import com.campusflow.meetup.repository.MeetupSpotRepository;
import com.campusflow.moderation.service.ContentFilter;
import com.campusflow.notification.service.NotificationMessages;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.urgent.dto.UrgentDtos.CreateUrgentRequest;
import com.campusflow.urgent.dto.UrgentDtos.UrgentResponseView;
import com.campusflow.urgent.dto.UrgentDtos.UrgentView;
import com.campusflow.urgent.entity.UrgentRequest;
import com.campusflow.urgent.entity.UrgentResponse;
import com.campusflow.urgent.entity.UrgentStatus;
import com.campusflow.urgent.event.UrgentRequestCreatedEvent;
import com.campusflow.urgent.repository.UrgentRequestRepository;
import com.campusflow.urgent.repository.UrgentResponseRepository;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Cần gấp ở trường": short requests for help right now, visible only inside the requester's
 * university and gone after 30-120 minutes. Online students of that university are told at once;
 * the requester picks one helper and only then do the two see each other's contact details.
 */
@Service
@RequiredArgsConstructor
public class UrgentService {

    static final Set<Integer> DURATIONS = Set.of(30, 60, 120);
    static final int DEFAULT_MINUTES = 60;
    static final int MAX_ACTIVE_PER_USER = 2;

    private final UrgentRequestRepository requestRepository;
    private final UrgentResponseRepository responseRepository;
    private final UserRepository userRepository;
    private final UserBlockRepository blockRepository;
    private final MeetupSpotRepository spotRepository;
    private final ContentFilter contentFilter;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher events;

    @Transactional
    public UrgentView create(Long userId, CreateUrgentRequest request) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        if (user.getUniversity() == null) {
            throw ApiException.badRequest("Urgent requests need a known university; yours could not be detected from your email");
        }
        Instant now = Instant.now();
        if (requestRepository.countActiveForUser(userId, now) >= MAX_ACTIVE_PER_USER) {
            throw ApiException.conflict("You can have at most " + MAX_ACTIVE_PER_USER + " urgent requests open at once");
        }
        contentFilter.screen(request.content(), request.placeNote());
        MeetupSpot spot = null;
        if (request.spotId() != null) {
            spot = spotRepository.findById(request.spotId())
                    .filter(found -> found.getUniversity().getId().equals(user.getUniversity().getId()))
                    .orElseThrow(() -> ApiException.badRequest("Choose a meetup spot of your university"));
        }
        int minutes = request.minutes() != null && DURATIONS.contains(request.minutes()) ? request.minutes() : DEFAULT_MINUTES;
        UrgentRequest saved = requestRepository.save(UrgentRequest.builder()
                .user(user)
                .university(user.getUniversity())
                .spot(spot)
                .placeNote(blankToNull(request.placeNote()))
                .content(request.content().strip())
                .expiresAt(now.plus(Duration.ofMinutes(minutes)))
                .build());
        UrgentView view = UrgentView.of(saved, now, 0, false, List.of(), null);
        events.publishEvent(new UrgentRequestCreatedEvent(user.getUniversity().getId(), userId, view));
        return UrgentView.of(saved, now, 0, true, List.of(), null);
    }

    /** The board of the viewer's university: open, unexpired requests, without people they blocked (either way). */
    @Transactional(readOnly = true)
    public List<UrgentView> board(Long userId) {
        User viewer = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        if (viewer.getUniversity() == null) {
            return List.of();
        }
        Instant now = Instant.now();
        List<UrgentRequest> requests = requestRepository.findBoard(viewer.getUniversity().getId(), now).stream()
                .filter(request -> request.isOwnedBy(userId) || !blockRepository.existsEitherWay(userId, request.getUser().getId()))
                .toList();
        Map<Long, Long> counts = requests.isEmpty() ? Map.of()
                : responseRepository.countByRequestIds(requests.stream().map(UrgentRequest::getId).toList()).stream()
                        .collect(Collectors.toMap(UrgentResponseRepository.ResponseCount::getRequestId,
                                UrgentResponseRepository.ResponseCount::getCount));
        return requests.stream()
                .map(request -> UrgentView.of(request, now, counts.getOrDefault(request.getId(), 0L), request.isOwnedBy(userId),
                        List.of(), null))
                .toList();
    }

    /** The viewer's own requests of the last 24 hours, with everything the requester may see. */
    @Transactional(readOnly = true)
    public List<UrgentView> mine(Long userId) {
        Instant now = Instant.now();
        return requestRepository.findByUserIdAndCreatedAtAfterOrderByCreatedAtDesc(userId, now.minus(Duration.ofDays(1)))
                .stream().map(request -> detailFor(request, userId, now)).toList();
    }

    @Transactional(readOnly = true)
    public UrgentView get(Long userId, Long requestId) {
        return detailFor(loadVisible(userId, requestId), userId, Instant.now());
    }

    @Transactional
    public UrgentView respond(Long userId, Long requestId, String message) {
        UrgentRequest request = loadVisible(userId, requestId);
        Instant now = Instant.now();
        if (request.isOwnedBy(userId)) {
            throw ApiException.badRequest("You cannot answer your own request");
        }
        if (!request.isActive(now)) {
            throw ApiException.conflict("This request is no longer open");
        }
        if (blockRepository.existsEitherWay(userId, request.getUser().getId())) {
            throw ApiException.forbidden("You cannot contact this user");
        }
        if (responseRepository.existsByRequestIdAndUserId(requestId, userId)) {
            throw ApiException.conflict("You have already offered to help");
        }
        contentFilter.screen(message);
        UrgentResponse response = responseRepository.save(UrgentResponse.builder()
                .request(request).user(userRepository.getReferenceById(userId)).message(message.strip()).build());
        notificationService.create(NotificationMessages.forUrgentResponse(request, response.getUser()));
        return detailFor(request, userId, now);
    }

    /** The requester picks who helps; the two now see each other's contact details. */
    @Transactional
    public UrgentView choose(Long userId, Long requestId, Long responseId) {
        UrgentRequest request = loadOwn(userId, requestId);
        Instant now = Instant.now();
        if (request.getStatus() != UrgentStatus.OPEN) {
            throw ApiException.conflict("This request is already closed");
        }
        UrgentResponse response = responseRepository.findById(responseId)
                .filter(found -> found.getRequest().getId().equals(requestId))
                .orElseThrow(() -> ApiException.notFound("Offer not found"));
        request.setStatus(UrgentStatus.RESOLVED);
        request.setHelper(response.getUser());
        request.setResolvedAt(now);
        notificationService.create(NotificationMessages.forUrgentHelperChosen(request));
        return detailFor(request, userId, now);
    }

    @Transactional
    public UrgentView cancel(Long userId, Long requestId) {
        UrgentRequest request = loadOwn(userId, requestId);
        if (request.getStatus() == UrgentStatus.OPEN) {
            request.setStatus(UrgentStatus.CANCELLED);
        }
        return detailFor(request, userId, Instant.now());
    }

    @Transactional(readOnly = true)
    public List<SpotResponse> spots(Long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        if (user.getUniversity() == null) {
            return List.of();
        }
        return spotRepository.findByUniversityIdInOrderByUniversityIdAscNameAsc(List.of(user.getUniversity().getId()))
                .stream().map(SpotResponse::from).toList();
    }

    private UrgentView detailFor(UrgentRequest request, Long viewerId, Instant now) {
        List<UrgentResponse> responses = responseRepository.findByRequestIdOrderByIdAsc(request.getId());
        boolean mine = request.isOwnedBy(viewerId);
        List<UrgentResponseView> visible = responses.stream()
                .filter(response -> mine || response.getUser().getId().equals(viewerId))
                .map(UrgentResponseView::from)
                .toList();
        ContactInfo contact = null;
        if (request.getHelper() != null) {
            if (mine) {
                contact = ContactInfo.from(request.getHelper());
            } else if (request.getHelper().getId().equals(viewerId)) {
                contact = ContactInfo.from(request.getUser());
            }
        }
        return UrgentView.of(request, now, responses.size(), mine, visible, contact);
    }

    /** Same university only; another university's requests do not exist for the viewer. */
    private UrgentRequest loadVisible(Long userId, Long requestId) {
        User viewer = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        return requestRepository.findWithDetailsById(requestId)
                .filter(request -> request.isOwnedBy(userId)
                        || (viewer.getUniversity() != null && request.getUniversity().getId().equals(viewer.getUniversity().getId())))
                .orElseThrow(() -> ApiException.notFound("Request not found"));
    }

    private UrgentRequest loadOwn(Long userId, Long requestId) {
        return requestRepository.findWithDetailsById(requestId)
                .filter(request -> request.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Request not found"));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
