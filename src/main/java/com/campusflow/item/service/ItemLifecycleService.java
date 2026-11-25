package com.campusflow.item.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.item.dto.ItemDetailResponse;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.repository.ItemRepository;
import com.campusflow.notification.service.NotificationMessages;
import com.campusflow.notification.service.NotificationService;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What happens to a listing over time: owners bump it back to the top of "newest", views are
 * counted, and listings nobody refreshed for a long time are hidden so the home page only shows
 * things that are probably still available.
 */
@Slf4j
@Service
public class ItemLifecycleService {

    /** One viewer (user or IP) counts at most once per item in this window, so refreshing does not inflate views. */
    private static final Duration VIEW_DEDUP_WINDOW = Duration.ofHours(1);

    private final ItemRepository itemRepository;
    private final ItemService itemService;
    private final NotificationService notificationService;
    private final Duration bumpCooldown;
    private final Duration expireAfter;
    private final Cache<String, Boolean> recentViews = Caffeine.newBuilder()
            .expireAfterWrite(VIEW_DEDUP_WINDOW)
            .maximumSize(200_000)
            .build();

    public ItemLifecycleService(ItemRepository itemRepository, ItemService itemService,
            NotificationService notificationService,
            @Value("${app.items.bump-cooldown}") Duration bumpCooldown,
            @Value("${app.items.expire-after}") Duration expireAfter) {
        this.itemRepository = itemRepository;
        this.itemService = itemService;
        this.notificationService = notificationService;
        this.bumpCooldown = bumpCooldown;
        this.expireAfter = expireAfter;
    }

    /** Moves an available listing back to the top of "newest"; allowed once per cooldown (24h by default). */
    @Transactional
    public ItemDetailResponse bump(Long userId, Long itemId) {
        Item item = itemService.getOwnedItem(userId, itemId);
        if (item.getStatus() != ItemStatus.AVAILABLE) {
            throw ApiException.conflict("Only available listings can be bumped");
        }
        Instant now = Instant.now();
        Instant nextAllowed = item.getBumpedAt().plus(bumpCooldown);
        if (now.isBefore(nextAllowed)) {
            long hours = Math.max(1, Duration.between(now, nextAllowed).toHours() + 1);
            throw ApiException.conflict("You can bump this listing again in " + hours + " hours");
        }
        item.setBumpedAt(now);
        return ItemDetailResponse.from(item);
    }

    /**
     * Counts a view of the detail page. Owners looking at their own listing are not counted, and each
     * viewer (logged-in user, otherwise IP address) counts once per hour.
     */
    @Transactional
    public void recordView(Long itemId, Long ownerId, Long viewerId, String ipAddress) {
        if (viewerId != null && viewerId.equals(ownerId)) {
            return;
        }
        String viewer = viewerId != null ? "u" + viewerId : "ip" + ipAddress;
        if (recentViews.asMap().putIfAbsent(itemId + ":" + viewer, Boolean.TRUE) == null) {
            itemRepository.incrementViews(itemId);
        }
    }

    /** Hides stale listings and tells their owners; run nightly by the housekeeping job. */
    @Transactional
    public int hideStaleListings(Instant now) {
        List<Item> stale = itemRepository.findByStatusAndBumpedAtBefore(ItemStatus.AVAILABLE, now.minus(expireAfter));
        for (Item item : stale) {
            item.setStatus(ItemStatus.HIDDEN);
            notificationService.create(NotificationMessages.forItemExpired(item, expireAfter.toDays()));
        }
        if (!stale.isEmpty()) {
            log.info("Hid {} listings not refreshed for {} days", stale.size(), expireAfter.toDays());
        }
        return stale.size();
    }
}
