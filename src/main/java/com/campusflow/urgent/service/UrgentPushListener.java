package com.campusflow.urgent.service;

import com.campusflow.block.repository.UserBlockRepository;
import com.campusflow.realtime.WebSocketConfig;
import com.campusflow.urgent.event.UrgentRequestCreatedEvent;
import com.campusflow.user.repository.UserRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Tells students of the same university who are online right now about a new urgent request.
 * Offline students see it on the board when they open the app; nothing is stored per recipient,
 * so a busy campus does not fill the notification table.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UrgentPushListener {

    private final SimpMessagingTemplate messagingTemplate;
    private final SimpUserRegistry userRegistry;
    private final UserRepository userRepository;
    private final UserBlockRepository blockRepository;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public void onCreated(UrgentRequestCreatedEvent event) {
        List<Long> online = userRegistry.getUsers().stream()
                .map(SimpUser::getName)
                .filter(name -> name.chars().allMatch(Character::isDigit))
                .map(Long::valueOf)
                .filter(id -> !id.equals(event.authorId()))
                .toList();
        if (online.isEmpty()) {
            return;
        }
        int sent = 0;
        for (Long recipient : userRepository.findActiveIdsInUniversity(event.universityId(), online)) {
            if (!blockRepository.existsEitherWay(recipient, event.authorId())) {
                messagingTemplate.convertAndSendToUser(recipient.toString(), WebSocketConfig.URGENT_QUEUE, event.request());
                sent++;
            }
        }
        log.debug("Urgent request {} pushed to {} online student(s)", event.request().id(), sent);
    }
}
