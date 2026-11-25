package com.campusflow.favorite.service;

import com.campusflow.common.dto.PageQuery;
import com.campusflow.common.dto.PageResponse;
import com.campusflow.common.exception.ApiException;
import com.campusflow.favorite.entity.ItemFavorite;
import com.campusflow.favorite.repository.ItemFavoriteRepository;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.service.ItemService;
import com.campusflow.user.repository.UserRepository;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saved listings. Saving is private: owners only ever see a count, never who saved their item.
 * Saved items that are later hidden, removed or deleted simply drop out of the list.
 */
@Service
@RequiredArgsConstructor
public class FavoriteService {

    static final int MAX_FAVORITES = 200;
    /** Completed items stay in the list (greyed out in the UI) so the student sees they are gone. */
    private static final Set<ItemStatus> LISTED_STATUSES =
            EnumSet.of(ItemStatus.AVAILABLE, ItemStatus.IN_TRANSACTION, ItemStatus.COMPLETED);

    private final ItemFavoriteRepository favoriteRepository;
    private final ItemService itemService;
    private final UserRepository userRepository;

    /** Idempotent: saving an item twice keeps one entry. */
    @Transactional
    public void add(Long userId, Long itemId) {
        Item item = itemService.getVisibleItem(itemId, userId);
        if (item.isOwnedBy(userId)) {
            throw ApiException.badRequest("You cannot save your own item");
        }
        ItemFavorite.Key key = new ItemFavorite.Key(userId, itemId);
        if (favoriteRepository.existsById(key)) {
            return;
        }
        if (favoriteRepository.countByIdUserId(userId) >= MAX_FAVORITES) {
            throw ApiException.conflict("You can save at most " + MAX_FAVORITES + " items; remove some first");
        }
        favoriteRepository.save(ItemFavorite.builder()
                .id(key)
                .user(userRepository.getReferenceById(userId))
                .item(item)
                .build());
    }

    /** Idempotent: removing an item that is not saved does nothing. */
    @Transactional
    public void remove(Long userId, Long itemId) {
        favoriteRepository.deleteById(new ItemFavorite.Key(userId, itemId));
    }

    @Transactional(readOnly = true)
    public PageResponse<ItemSummaryResponse> list(Long userId, Integer page, Integer size) {
        return PageResponse.of(
                favoriteRepository.findVisibleForUser(userId, LISTED_STATUSES, PageQuery.of(page, size, Sort.unsorted())),
                favorite -> ItemSummaryResponse.from(favorite.getItem()));
    }

    /** Ids of every saved item, so lists can show a filled heart without one request per card. */
    @Transactional(readOnly = true)
    public List<Long> savedItemIds(Long userId) {
        return favoriteRepository.findItemIdsByUserId(userId);
    }

    @Transactional(readOnly = true)
    public long countForItem(Long itemId) {
        return favoriteRepository.countByIdItemId(itemId);
    }
}
