package com.campusflow.item.service;

import com.campusflow.common.exception.ApiException;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.item.dto.PriceSuggestionResponse;
import com.campusflow.item.entity.Item;
import com.campusflow.item.entity.ItemCondition;
import com.campusflow.item.repository.ItemRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Data-driven help for students who do not know what their used item is worth, and "similar
 * listings" for buyers. Plain statistics over CampusFlow's own data; no external service.
 */
@Service
@RequiredArgsConstructor
public class PricingService {

    /** Fewer completed sales than this and current listings are mixed in. */
    static final int MIN_COMPLETED = 3;
    /** Fewer prices than this and no suggestion is made at all. */
    static final int MIN_SAMPLE = 2;
    private static final int MAX_SAMPLE = 200;
    private static final int SIMILAR_CANDIDATES = 100;
    private static final BigDecimal ROUND_TO = BigDecimal.valueOf(1000);
    private static final Set<String> STOPWORDS = Set.of("ban", "can", "cho", "con", "moi", "cu", "va", "cua", "the",
            "nhu", "rat", "dep", "tot", "gia", "re", "pass", "thanh", "ly", "do", "mon", "cai", "chiec", "bo");

    private final ItemRepository itemRepository;

    /**
     * Reference prices for a category (and condition when there is enough data). Uses the median
     * and the middle half (25th to 75th percentile), so a few absurd prices do not skew the advice.
     */
    @Transactional(readOnly = true)
    public PriceSuggestionResponse suggest(Long categoryId, ItemCondition condition) {
        PriceSuggestionResponse withCondition = condition == null ? null : suggestFor(categoryId, condition);
        if (withCondition != null && !"NONE".equals(withCondition.basis())) {
            return withCondition;
        }
        return suggestFor(categoryId, null);
    }

    private PriceSuggestionResponse suggestFor(Long categoryId, ItemCondition condition) {
        PageRequest limit = PageRequest.of(0, MAX_SAMPLE);
        List<BigDecimal> completed = itemRepository.completedSalePrices(categoryId, condition, limit);
        List<BigDecimal> prices = new ArrayList<>(completed);
        int listed = 0;
        if (completed.size() < MIN_COMPLETED) {
            List<BigDecimal> open = itemRepository.listedSalePrices(categoryId, condition, limit);
            listed = open.size();
            prices.addAll(open);
        }
        if (prices.size() < MIN_SAMPLE) {
            return PriceSuggestionResponse.none();
        }
        prices.sort(Comparator.naturalOrder());
        return new PriceSuggestionResponse(
                listed == 0 ? "COMPLETED" : "MIXED",
                condition != null,
                completed.size(),
                listed,
                prices.getFirst(),
                percentile(prices, 0.25),
                percentile(prices, 0.5),
                percentile(prices, 0.75),
                prices.getLast());
    }

    /** Linear interpolation between the closest ranks, rounded to the nearest 1,000 VND. */
    static BigDecimal percentile(List<BigDecimal> sorted, double fraction) {
        double rank = fraction * (sorted.size() - 1);
        int low = (int) Math.floor(rank);
        int high = (int) Math.ceil(rank);
        BigDecimal lowValue = sorted.get(low);
        BigDecimal value = lowValue.add(sorted.get(high).subtract(lowValue).multiply(BigDecimal.valueOf(rank - low)));
        return value.divide(ROUND_TO, 0, RoundingMode.HALF_UP).multiply(ROUND_TO);
    }

    /**
     * Open listings in the same category, ranked by how many title words they share with this one,
     * then by how close their price is. Never includes the item itself.
     */
    @Transactional(readOnly = true)
    public List<ItemSummaryResponse> similar(Long itemId, int size) {
        Item item = itemRepository.findWithDetailsById(itemId).orElseThrow(() -> ApiException.notFound("Item not found"));
        Set<String> words = words(item.getTitle());
        BigDecimal price = item.getPrice() == null ? BigDecimal.ZERO : item.getPrice();
        return itemRepository.findSimilarCandidates(item.getCategory().getId(), itemId, PageRequest.of(0, SIMILAR_CANDIDATES))
                .stream()
                .sorted(Comparator.comparingInt((Item other) -> -shared(words, words(other.getTitle())))
                        .thenComparing(other -> priceDistance(price, other.getPrice()))
                        .thenComparing(Item::getBumpedAt, Comparator.reverseOrder()))
                .limit(Math.clamp(size, 1, 12))
                .map(ItemSummaryResponse::from)
                .toList();
    }

    private static int shared(Set<String> a, Set<String> b) {
        return (int) a.stream().filter(b::contains).count();
    }

    private static BigDecimal priceDistance(BigDecimal price, BigDecimal other) {
        return (other == null ? BigDecimal.ZERO : other).subtract(price).abs();
    }

    /** Lower-case, accent-free title words, without filler words and very short ones. */
    static Set<String> words(String title) {
        String plain = Normalizer.normalize(title.toLowerCase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return Arrays.stream(plain.split("[^a-z0-9]+"))
                .filter(word -> word.length() >= 2 && !STOPWORDS.contains(word))
                .collect(Collectors.toSet());
    }
}
