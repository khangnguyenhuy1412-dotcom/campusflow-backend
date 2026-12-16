package com.campusflow.item.service;

import com.campusflow.trust.service.TrustService;
import com.campusflow.category.entity.Category;
import com.campusflow.category.service.CategoryService;
import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.favorite.repository.ItemFavoriteRepository;
import com.campusflow.item.dto.ItemDetailResponse;
import com.campusflow.item.dto.ItemRequest;
import com.campusflow.item.dto.ItemSearchCriteria;
import com.campusflow.item.dto.ItemSort;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemImage;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.entity.ItemType;
import com.campusflow.item.repository.ItemRepository;
import com.campusflow.item.repository.ItemSpecifications;
import com.campusflow.storage.StoredFileCleanup;
import com.campusflow.university.entity.University;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import com.campusflow.wanted.event.ItemPublishedEvent;
import com.campusflow.moderation.service.AutoModerationService;
import com.campusflow.moderation.service.ContentFilter;
import com.campusflow.moderation.service.ContentFilter.Screening;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ItemService {

    /** What other users can see on someone's profile. */
    private static final Set<ItemStatus> OWNER_ONLY_STATUSES = EnumSet.of(ItemStatus.HIDDEN, ItemStatus.REMOVED);
    private static final Set<ItemStatus> PUBLIC_PROFILE_STATUSES = EnumSet.of(ItemStatus.AVAILABLE, ItemStatus.IN_TRANSACTION);
    /** Everything the owner can still see in "my items" (deleted items are gone for everyone). */
    private static final Set<ItemStatus> OWNER_VISIBLE_STATUSES = EnumSet.complementOf(EnumSet.of(ItemStatus.DELETED));
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    private final ItemRepository itemRepository;
    private final UserRepository userRepository;
    private final CategoryService categoryService;
    private final ExchangeService exchangeService;
    private final StoredFileCleanup storedFileCleanup;
    private final ApplicationEventPublisher events;
    private final ItemFavoriteRepository favoriteRepository;
    private final ContentFilter contentFilter;
    private final AutoModerationService autoModeration;
    private final TrustService trustService;

    @Transactional(readOnly = true)
    public PageResponse<ItemSummaryResponse> search(ItemSearchCriteria criteria, ItemSort sort, Integer page, Integer size) {
        return search(criteria, sort, page, size, null, false);
    }

    /** With {@code sameUniversity}, only items from students of the current user's university are shown. */
    @Transactional(readOnly = true)
    public PageResponse<ItemSummaryResponse> search(ItemSearchCriteria criteria, ItemSort sort, Integer page,
            Integer size, Long currentUserId, boolean sameUniversity) {
        if (sameUniversity) {
            criteria = criteria.withUniversityId(currentUniversityId(currentUserId));
        }
        if (criteria.minPrice() != null && criteria.maxPrice() != null
                && criteria.minPrice().compareTo(criteria.maxPrice()) > 0) {
            throw ApiException.badRequest("minPrice must not be greater than maxPrice");
        }
        ItemSort safeSort = sort == null ? ItemSort.NEWEST : sort;
        return PageResponse.of(
                itemRepository.findAll(ItemSpecifications.publicSearch(criteria), PageQuery.of(page, size, safeSort.toSort())),
                ItemSummaryResponse::from);
    }

    private Long currentUniversityId(Long userId) {
        if (userId == null) {
            throw ApiException.unauthorized("Log in to filter by your university");
        }
        return userRepository.findById(userId)
                .map(User::getUniversity)
                .map(University::getId)
                .orElseThrow(() -> ApiException.badRequest("Your university is not recognised yet"));
    }

    /** Hidden and removed items are only visible to their owner; for everyone else they do not exist. */
    @Transactional(readOnly = true)
    public ItemDetailResponse getDetail(Long itemId, Long currentUserId) {
        return ItemDetailResponse.from(getVisibleItem(itemId, currentUserId))
                .withFavoriteCount(favoriteRepository.countByIdItemId(itemId));
    }

    /**
     * The item as the viewer may see it (null viewer = anonymous). Runs in the caller's
     * transaction; also used for comments, which are visible exactly when the item is.
     */
    public Item getVisibleItem(Long itemId, Long viewerId) {
        return itemRepository.findWithDetailsById(itemId)
                .filter(found -> found.getStatus() != ItemStatus.DELETED)
                .filter(found -> !OWNER_ONLY_STATUSES.contains(found.getStatus()) || found.isOwnedBy(viewerId))
                .orElseThrow(ItemService::itemNotFound);
    }

    @Transactional(readOnly = true)
    public PageResponse<ItemSummaryResponse> listPublicByOwner(Long ownerId, Integer page, Integer size) {
        if (userRepository.findById(ownerId).filter(User::isActive).isEmpty()) {
            throw ApiException.notFound("User not found");
        }
        return PageResponse.of(
                itemRepository.findByOwnerIdAndStatusIn(ownerId, PUBLIC_PROFILE_STATUSES, PageQuery.of(page, size, NEWEST_FIRST)),
                ItemSummaryResponse::from);
    }

    /** All of the current user's own items, optionally filtered by status. */
    @Transactional(readOnly = true)
    public PageResponse<ItemSummaryResponse> listMine(Long userId, ItemStatus status, Integer page, Integer size) {
        if (status == ItemStatus.DELETED) {
            throw ApiException.badRequest("Deleted items are not listed");
        }
        Set<ItemStatus> statuses = status == null ? OWNER_VISIBLE_STATUSES : EnumSet.of(status);
        return PageResponse.of(
                itemRepository.findByOwnerIdAndStatusIn(userId, statuses, PageQuery.of(page, size, NEWEST_FIRST)),
                ItemSummaryResponse::from);
    }

    @Transactional
    public ItemDetailResponse create(Long userId, ItemRequest request) {
        User owner = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        trustService.requireCanTrade(userId);
        Screening screening = screen(request);
        Item item = Item.builder().owner(owner).build();
        apply(item, request);
        Item saved = itemRepository.save(item);
        autoModeration.flagItem(saved, screening);
        events.publishEvent(new ItemPublishedEvent(saved.getId()));
        return ItemDetailResponse.from(saved);
    }

    @Transactional
    public ItemDetailResponse update(Long userId, Long itemId, ItemRequest request) {
        Item item = getOwnedItem(userId, itemId);
        requireEditable(item);
        Screening screening = screen(request);
        apply(item, request);
        autoModeration.flagItem(item, screening);
        return ItemDetailResponse.from(item);
    }

    /** Owner hides a listing from search or shows it again. */
    @Transactional
    public ItemDetailResponse setHidden(Long userId, Long itemId, boolean hidden) {
        Item item = getOwnedItem(userId, itemId);
        requireEditable(item);
        item.setStatus(hidden ? ItemStatus.HIDDEN : ItemStatus.AVAILABLE);
        if (!hidden) {
            // Showing a listing again counts as refreshing it (also after it was hidden for being stale)
            item.setBumpedAt(Instant.now());
        }
        return ItemDetailResponse.from(item);
    }

    @Transactional
    public void delete(Long userId, Long itemId) {
        Item item = getOwnedItem(userId, itemId);
        if (!item.isEditable()) {
            throw ApiException.conflict("Items in an active or completed exchange cannot be deleted; hide them instead");
        }
        // Open requests for the item, and requests offering it, are cancelled and the people involved told
        exchangeService.closeAllFor(item);

        // Soft delete: the row stays for exchange history and reviews; the photos are not needed any more
        List<String> files = new ArrayList<>();
        for (ItemImage image : item.getImages()) {
            files.add(image.getImageUrl());
            files.add(image.getThumbnailUrl());
        }
        item.getImages().clear();
        item.setStatus(ItemStatus.DELETED);
        storedFileCleanup.deleteAfterCommit(files);
    }

    /**
     * Loads an item and checks that the user owns it. Used by every write operation, inside its
     * transaction. Deleted items behave as if they do not exist.
     */
    public Item getOwnedItem(Long userId, Long itemId) {
        Item item = itemRepository.findWithDetailsById(itemId)
                .filter(found -> found.getStatus() != ItemStatus.DELETED)
                .orElseThrow(ItemService::itemNotFound);
        if (!item.isOwnedBy(userId)) {
            throw ApiException.forbidden("You can only change your own items");
        }
        return item;
    }

    private void apply(Item item, ItemRequest request) {
        if (request.itemType() != ItemType.SALE && request.price() != null && request.price().signum() > 0) {
            throw ApiException.badRequest("Only SALE listings can have a price");
        }
        Category category = categoryService.getEntity(request.categoryId());
        item.setCategory(category);
        item.setTitle(request.title().trim());
        item.setDescription(request.description().trim());
        item.setItemType(request.itemType());
        item.setCondition(request.condition());
        item.setLocation(trimToNull(request.location()));

        // Price and exchange preference only make sense for some listing types
        switch (request.itemType()) {
            case SALE -> {
                if (request.price() == null || request.price().signum() <= 0) {
                    throw ApiException.badRequest("A SALE listing needs a price greater than 0");
                }
                item.setPrice(request.price());
                item.setExchangePreference(null);
                item.setShippingAvailable(Boolean.TRUE.equals(request.shippingAvailable()));
                item.setPrepaidOnly(Boolean.TRUE.equals(request.prepaidOnly()));
            }
            case EXCHANGE -> {
                item.setShippingAvailable(false);
                item.setPrepaidOnly(false);
                item.setPrice(BigDecimal.ZERO);
                item.setExchangePreference(trimToNull(request.exchangePreference()));
            }
            case GIVEAWAY -> {
                // A gift can be posted; the receiver pays the courier on delivery, nothing goes through CampusFlow
                item.setShippingAvailable(Boolean.TRUE.equals(request.shippingAvailable()));
                item.setPrepaidOnly(false);
                item.setPrice(BigDecimal.ZERO);
                item.setExchangePreference(null);
            }
        }
    }

    private Screening screen(ItemRequest request) {
        return contentFilter.screen(request.title(), request.description(), request.exchangePreference(), request.location());
    }

    private static void requireEditable(Item item) {
        if (!item.isEditable()) {
            throw ApiException.conflict("Items in an active or completed exchange cannot be changed");
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException itemNotFound() {
        return ApiException.notFound("Item not found");
    }
}
