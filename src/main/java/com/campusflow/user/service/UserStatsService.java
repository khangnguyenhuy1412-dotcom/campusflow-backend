package com.campusflow.user.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.exchange.entity.ExchangeStatus;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.favorite.repository.ItemFavoriteRepository;
import com.campusflow.item.entity.ItemStatus;
import com.campusflow.item.repository.ItemRepository;
import com.campusflow.user.dto.UserStatsResponse;
import com.campusflow.user.entity.User;
import com.campusflow.user.repository.UserRepository;
import java.util.EnumMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Aggregates for one student's own dashboard; a handful of indexed COUNT/SUM queries. */
@Service
@RequiredArgsConstructor
public class UserStatsService {

    private final UserRepository userRepository;
    private final ItemRepository itemRepository;
    private final ItemFavoriteRepository favoriteRepository;
    private final ExchangeRequestRepository exchangeRepository;

    @Transactional(readOnly = true)
    public UserStatsResponse forUser(Long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        Map<ItemStatus, Long> byStatus = new EnumMap<>(ItemStatus.class);
        itemRepository.countByStatusForOwner(userId).forEach(row -> byStatus.put(row.getStatus(), row.getCount()));
        return new UserStatsResponse(
                new UserStatsResponse.ListingCounts(
                        byStatus.getOrDefault(ItemStatus.AVAILABLE, 0L),
                        byStatus.getOrDefault(ItemStatus.IN_TRANSACTION, 0L),
                        byStatus.getOrDefault(ItemStatus.COMPLETED, 0L),
                        byStatus.getOrDefault(ItemStatus.HIDDEN, 0L),
                        byStatus.getOrDefault(ItemStatus.REMOVED, 0L)),
                itemRepository.sumViewsForOwner(userId),
                favoriteRepository.countForOwner(userId, ItemStatus.DELETED),
                exchangeRepository.countByItemOwnerIdAndStatus(userId, ExchangeStatus.COMPLETED),
                exchangeRepository.countByRequesterIdAndStatus(userId, ExchangeStatus.COMPLETED),
                user.getReputationScore(),
                user.getReviewCount());
    }
}
