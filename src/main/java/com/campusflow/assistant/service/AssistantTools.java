package com.campusflow.assistant.service;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Tool;
import com.campusflow.category.dto.CategoryResponse;
import com.campusflow.category.service.CategoryService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.dispute.entity.DisputeStatus;
import com.campusflow.dispute.repository.DisputeRepository;
import com.campusflow.exchange.dto.ExchangeRequestResponse;
import com.campusflow.exchange.service.ExchangeService;
import com.campusflow.exchange.repository.ExchangeRequestRepository;
import com.campusflow.item.dto.ItemDetailResponse;
import com.campusflow.item.dto.ItemSearchCriteria;
import com.campusflow.item.dto.ItemSort;
import com.campusflow.item.dto.ItemSummaryResponse;
import com.campusflow.item.dto.PriceSuggestionResponse;
import com.campusflow.item.entity.ItemCondition;
import com.campusflow.item.entity.ItemType;
import com.campusflow.item.service.ItemService;
import com.campusflow.item.service.PricingService;
import com.campusflow.user.dto.BadgeResponse;
import com.campusflow.user.dto.PublicProfileResponse;
import com.campusflow.user.service.BadgeService;
import com.campusflow.user.service.UserService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The only things the chat assistant can do: read public marketplace data through the same
 * services the web app uses, with the asking student's permissions. Nothing here writes, and no
 * tool returns emails, phone numbers, messages or anything else that is not already public.
 * The model never sees the database; it can only ask for one of these named, read-only calls.
 */
@Service
@RequiredArgsConstructor
public class AssistantTools {

    static final int MAX_RESULTS = 8;
    static final int MAX_KEYWORDS = 5;
    private static final int DESCRIPTION_CHARS = 600;
    private static final Duration NEW_ACCOUNT = Duration.ofDays(14);

    private final ItemService itemService;
    private final CategoryService categoryService;
    private final PricingService pricingService;
    private final UserService userService;
    private final BadgeService badgeService;
    private final ExchangeRequestRepository exchangeRepository;
    private final DisputeRepository disputeRepository;
    private final ExchangeService exchangeService;

    /** What one tool call produced: JSON-like data for the model, plus listings the web app may show as cards. */
    public record Outcome(Object data, List<ItemSummaryResponse> items, boolean staffRequested) {

        static Outcome of(Object data) {
            return new Outcome(data, List.of(), false);
        }
    }

    public List<Tool> definitions() {
        String categorySlugs = String.join(", ", categoryService.findAll().stream().map(CategoryResponse::slug).toList());
        return List.of(
                tool("search_items", """
                        Search listings that are for sale, free or for exchange right now. Use several short, concrete
                        Vietnamese keywords for vague requests (e.g. "đồ nấu ăn" -> "nồi cơm điện", "bếp từ", "chảo").
                        Returns at most %d listings, newest first.""".formatted(MAX_RESULTS),
                        Map.of(
                                "keywords", Map.of("type", "array", "maxItems", MAX_KEYWORDS,
                                        "items", Map.of("type", "string", "maxLength", 60),
                                        "description", "Search words; each is searched separately and results are merged"),
                                "category", Map.of("type", "string", "description", "Optional category slug: " + categorySlugs),
                                "itemType", Map.of("type", "string", "enum", List.of("SALE", "GIVEAWAY", "EXCHANGE")),
                                "condition", Map.of("type", "string", "enum", List.of("NEW", "LIKE_NEW", "USED")),
                                "minPrice", Map.of("type", "integer", "minimum", 0, "description", "VND"),
                                "maxPrice", Map.of("type", "integer", "minimum", 0, "description", "VND"),
                                "sameUniversity", Map.of("type", "boolean", "description", "Only the asking student's university"),
                                "sort", Map.of("type", "string", "enum", List.of("NEWEST", "PRICE_ASC", "PRICE_DESC"))),
                        List.of()),
                tool("get_item", "Details of one listing by its id: description, price, condition, status, seller id.",
                        Map.of("itemId", Map.of("type", "integer")), List.of("itemId")),
                tool("get_seller_trust", """
                        Trust facts about a seller by user id: rating, number of reviews, deals whose receiver
                        confirmed receipt, badges, account age and complaints decided against them as a seller.""",
                        Map.of("userId", Map.of("type", "integer")), List.of("userId")),
                tool("check_price", "Typical prices of similar listings in the same category and condition, for one listing id.",
                        Map.of("itemId", Map.of("type", "integer")), List.of("itemId")),
                tool("get_my_deal", """
                        One of the student's own deals by id (they must be the buyer/receiver or the seller/giver): status,
                        their role, price, payment, shipping and hand-over progress. Use it when they ask about a deal.""",
                        Map.of("exchangeId", Map.of("type", "integer")), List.of("exchangeId")),
                tool("contact_staff", """
                        Offer the student a conversation with the human moderation team. Use it for scams, lost money,
                        account bans, bugs, or anything you cannot answer from the guide or the tools.""",
                        Map.of("reason", Map.of("type", "string", "maxLength", 200)), List.of("reason")));
    }

    /**
     * Runs one tool call for the student; unknown tools and bad input come back as an error message for the model.
     * Deliberately not one transaction: each service call has its own, so a "not found" from one tool (e.g. a hidden
     * listing) is reported to the model instead of rolling back the whole answer.
     */
    public Outcome run(Long userId, String name, Map<String, Object> input) {
        try {
            return switch (name) {
                case "search_items" -> searchItems(userId, input);
                case "get_item" -> getItem(userId, longArg(input, "itemId"));
                case "get_seller_trust" -> Outcome.of(sellerTrust(longArg(input, "userId")));
                case "check_price" -> checkPrice(userId, longArg(input, "itemId"));
                case "get_my_deal" -> Outcome.of(myDeal(userId, longArg(input, "exchangeId")));
                case "contact_staff" -> new Outcome(Map.of("shown", "The student now sees a button to talk to the moderation team."),
                        List.of(), true);
                default -> Outcome.of(Map.of("error", "Unknown tool " + name));
            };
        } catch (ApiException | IllegalArgumentException e) {
            return Outcome.of(Map.of("error", e.getMessage()));
        }
    }

    private Outcome searchItems(Long userId, Map<String, Object> input) {
        List<String> keywords = new ArrayList<>();
        if (input.get("keywords") instanceof List<?> list) {
            list.stream().limit(MAX_KEYWORDS).map(String::valueOf).map(String::strip).filter(word -> !word.isEmpty())
                    .map(word -> word.length() > 60 ? word.substring(0, 60) : word).forEach(keywords::add);
        }
        if (keywords.isEmpty()) {
            keywords.add(null);
        }
        Long categoryId = null;
        if (input.get("category") instanceof String slug && !slug.isBlank()) {
            categoryId = categoryService.findAll().stream().filter(category -> category.slug().equals(slug))
                    .map(CategoryResponse::id).findFirst().orElse(null);
        }
        ItemType type = enumArg(input, "itemType", ItemType.class);
        ItemCondition condition = enumArg(input, "condition", ItemCondition.class);
        BigDecimal minPrice = priceArg(input, "minPrice");
        BigDecimal maxPrice = priceArg(input, "maxPrice");
        boolean sameUniversity = Boolean.TRUE.equals(input.get("sameUniversity"));
        ItemSort sort = input.get("sort") instanceof String value && List.of("PRICE_ASC", "PRICE_DESC").contains(value)
                ? ItemSort.valueOf(value) : ItemSort.NEWEST;

        Map<Long, ItemSummaryResponse> found = new LinkedHashMap<>();
        for (String keyword : keywords) {
            ItemSearchCriteria criteria = new ItemSearchCriteria(keyword, categoryId, type, condition, minPrice, maxPrice, null);
            itemService.search(criteria, sort, 0, MAX_RESULTS, userId, sameUniversity).content()
                    .forEach(item -> found.putIfAbsent(item.id(), item));
        }
        List<ItemSummaryResponse> items = found.values().stream().limit(MAX_RESULTS).toList();
        List<Map<String, Object>> data = items.stream().map(AssistantTools::summary).toList();
        return new Outcome(Map.of("count", data.size(), "items", data), items, false);
    }

    private Outcome getItem(Long userId, Long itemId) {
        ItemDetailResponse item = itemService.getDetail(itemId, userId);
        Map<String, Object> data = itemData(item);
        data.put("views", item.viewCount());
        return new Outcome(data, List.of(card(item)), false);
    }

    /**
     * Facts about a listing for the on-page safety note: the listing, how its price compares and its seller.
     * Nothing that changes on every page view, so the stored note can be reused.
     */
    public Map<String, Object> listingSafetyFacts(Long userId, Long itemId) {
        ItemDetailResponse item = itemService.getDetail(itemId, userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("listing", itemData(item));
        data.put("listingImages", item.images().size());
        data.put("shippingAvailable", item.shippingAvailable());
        if (item.price() != null && item.price().signum() > 0) {
            data.put("priceComparison", checkPrice(userId, itemId).data());
        }
        data.put("seller", sellerTrust(item.owner().id()));
        return data;
    }

    /** Public trust facts about a user (same as the chat assistant sees). */
    public Map<String, Object> publicTrustFacts(Long userId) {
        return sellerTrust(userId);
    }

    private Map<String, Object> myDeal(Long userId, Long exchangeId) {
        ExchangeRequestResponse deal = exchangeService.get(userId, exchangeId);
        boolean buyer = deal.requester().id().equals(userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", deal.id());
        data.put("status", deal.status());
        data.put("myRole", buyer ? "buyer/receiver" : "seller/giver");
        data.put("counterpart", buyer ? deal.owner().fullName() : deal.requester().fullName());
        data.put("counterpartUserId", buyer ? deal.owner().id() : deal.requester().id());
        data.put("item", deal.item().title());
        data.put("itemId", deal.item().id());
        data.put("itemType", deal.item().itemType());
        data.put("listedPrice", deal.item().price());
        data.put("agreedPrice", deal.agreedPrice());
        data.put("deliveryMethod", deal.deliveryMethod());
        data.put("amountDueOnline", deal.amountDue());
        data.put("payBy", deal.payBy());
        data.put("paidOnlineAt", deal.paidAt());
        data.put("shippedAt", deal.shippedAt());
        data.put("shippingCarrier", deal.shippingCarrier());
        data.put("handedOverAt", deal.deliveredAt());
        data.put("receiverConfirmed", deal.receiverConfirmed());
        data.put("receiverSaidNotReceived", deal.receiverObjected());
        data.put("completedAt", deal.completedAt());
        return data;
    }

    private static Map<String, Object> itemData(ItemDetailResponse item) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", item.id());
        data.put("title", item.title());
        data.put("description", truncate(item.description(), DESCRIPTION_CHARS));
        data.put("itemType", item.itemType());
        data.put("price", item.price());
        data.put("condition", item.condition());
        data.put("status", item.status());
        data.put("location", item.location());
        data.put("category", item.category().name());
        data.put("sellerId", item.owner().id());
        data.put("sellerName", item.owner().fullName());
        data.put("postedAt", item.createdAt());
        return data;
    }

    /** The listing as a card for the web app (same shape as search results). */
    private static ItemSummaryResponse card(ItemDetailResponse item) {
        String thumbnail = item.images().stream()
                .sorted((a, b) -> Boolean.compare(b.primary(), a.primary()))
                .map(image -> image.thumbnailUrl() != null ? image.thumbnailUrl() : image.url())
                .findFirst().orElse(null);
        return new ItemSummaryResponse(item.id(), item.title(), item.itemType(), item.price(), item.condition(),
                item.status(), item.location(), item.shippingAvailable(), thumbnail, item.category(), item.owner(),
                item.createdAt());
    }

    private Map<String, Object> sellerTrust(Long sellerId) {
        PublicProfileResponse profile = userService.getPublicProfile(sellerId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", profile.id());
        data.put("name", profile.fullName());
        data.put("university", profile.university());
        data.put("studentEmailVerified", profile.verified());
        data.put("joinedAt", profile.joinedAt());
        data.put("newAccount", profile.joinedAt() != null && profile.joinedAt().isAfter(Instant.now().minus(NEW_ACCOUNT)));
        data.put("rating", profile.reputationScore());
        data.put("reviewCount", profile.reviewCount());
        data.put("receiverConfirmedDeals", exchangeRepository.findVerifiedDeals(sellerId).size());
        data.put("complaintsLostAsSeller", disputeRepository.countByStatusAndExchangeRequest_Item_Owner_Id(
                DisputeStatus.RESOLVED_FOR_BUYER, sellerId));
        data.put("badges", badgeService.badgesOf(sellerId).stream().filter(BadgeResponse::earned).map(BadgeResponse::name).toList());
        return data;
    }

    private Outcome checkPrice(Long userId, Long itemId) {
        ItemDetailResponse item = itemService.getDetail(itemId, userId);
        PriceSuggestionResponse suggestion = pricingService.suggest(item.category().id(), item.condition());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("itemId", item.id());
        data.put("askingPrice", item.price());
        data.put("similarListings", suggestion.listedCount());
        data.put("similarSoldDeals", suggestion.completedCount());
        data.put("typicalLow", suggestion.p25());
        data.put("median", suggestion.median());
        data.put("typicalHigh", suggestion.p75());
        return Outcome.of(data);
    }

    private static Map<String, Object> summary(ItemSummaryResponse item) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", item.id());
        data.put("title", item.title());
        data.put("itemType", item.itemType());
        data.put("price", item.price());
        data.put("condition", item.condition());
        data.put("location", item.location());
        data.put("category", item.category().name());
        data.put("sellerId", item.owner().id());
        data.put("sellerName", item.owner().fullName());
        data.put("sellerUniversity", item.owner().university());
        return data;
    }

    static Tool tool(String name, String description, Map<String, Object> properties, List<String> required) {
        Tool.InputSchema.Properties.Builder props = Tool.InputSchema.Properties.builder();
        properties.forEach((key, schema) -> props.putAdditionalProperty(key, JsonValue.from(schema)));
        return Tool.builder()
                .name(name)
                .description(description)
                .inputSchema(Tool.InputSchema.builder().properties(props.build()).required(required).build())
                .build();
    }

    static Long longArg(Map<String, Object> input, String key) {
        if (input.get(key) instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalArgumentException(key + " must be a number");
    }

    private static BigDecimal priceArg(Map<String, Object> input, String key) {
        return input.get(key) instanceof Number number && number.longValue() >= 0 ? BigDecimal.valueOf(number.longValue()) : null;
    }

    private static <E extends Enum<E>> E enumArg(Map<String, Object> input, String key, Class<E> type) {
        if (input.get(key) instanceof String value) {
            try {
                return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
