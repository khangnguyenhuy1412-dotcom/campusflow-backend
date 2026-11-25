package com.campusflow.follow.service;

import com.campusflow.block.repository.UserBlockRepository;
import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.follow.entity.UserFollow;
import com.campusflow.follow.repository.UserFollowRepository;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.repository.ItemRepository;
import com.campusflow.notification.service.NotificationMessages;
import com.campusflow.notification.service.NotificationService;
import com.campusflow.user.dto.UserSummaryResponse;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import com.campusflow.wanted.event.ItemPublishedEvent;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Following sellers. Followers are told when the seller lists something new; the seller only sees
 * how many followers they have, not who.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowService {

    static final int MAX_FOLLOWING = 500;

    private final UserFollowRepository followRepository;
    private final UserRepository userRepository;
    private final UserBlockRepository blockRepository;
    private final ItemRepository itemRepository;
    private final NotificationService notificationService;

    /** Idempotent. Blocked users (either way) cannot follow each other. */
    @Transactional
    public void follow(Long userId, Long sellerId) {
        if (userId.equals(sellerId)) {
            throw ApiException.badRequest("You cannot follow yourself");
        }
        User seller = userRepository.findById(sellerId).filter(User::isActive)
                .orElseThrow(() -> ApiException.notFound("User not found"));
        if (blockRepository.existsEitherWay(userId, sellerId)) {
            throw ApiException.forbidden("You cannot follow this user");
        }
        UserFollow.Key key = new UserFollow.Key(userId, sellerId);
        if (followRepository.existsById(key)) {
            return;
        }
        if (followRepository.countByIdFollowerId(userId) >= MAX_FOLLOWING) {
            throw ApiException.conflict("You can follow at most " + MAX_FOLLOWING + " people");
        }
        followRepository.save(UserFollow.builder().id(key).follower(userRepository.getReferenceById(userId)).followed(seller).build());
    }

    @Transactional
    public void unfollow(Long userId, Long sellerId) {
        followRepository.deleteById(new UserFollow.Key(userId, sellerId));
    }

    @Transactional(readOnly = true)
    public PageResponse<UserSummaryResponse> following(Long userId, Integer page, Integer size) {
        return PageResponse.of(followRepository.findByIdFollowerIdOrderByCreatedAtDesc(userId, PageQuery.of(page, size, Sort.unsorted())),
                follow -> UserSummaryResponse.from(follow.getFollowed()));
    }

    @Transactional(readOnly = true)
    public List<Long> followingIds(Long userId) {
        return followRepository.findFollowedIds(userId);
    }

    @Transactional(readOnly = true)
    public long followerCount(Long userId) {
        return followRepository.countByIdFollowedId(userId);
    }

    /** After a listing is published (and committed), tell the seller's followers, in the background. */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onItemPublished(ItemPublishedEvent event) {
        itemRepository.findWithDetailsById(event.itemId())
                .filter(item -> item.getStatus() == ItemStatus.AVAILABLE)
                .ifPresent(this::notifyFollowers);
    }

    void notifyFollowers(Item item) {
        Long sellerId = item.getOwner().getId();
        int notified = 0;
        for (User follower : followRepository.findActiveFollowers(sellerId)) {
            if (!blockRepository.existsEitherWay(follower.getId(), sellerId)) {
                notificationService.create(NotificationMessages.forFollowedSellerListed(item, follower));
                notified++;
            }
        }
        log.debug("Item {} announced to {} follower(s)", item.getId(), notified);
    }
}
