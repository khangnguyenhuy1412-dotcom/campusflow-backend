package com.campusflow.ai;

import com.campusflow.ai.ListingAssistant.CategoryOption;
import com.campusflow.ai.ListingAssistant.Photo;
import com.campusflow.category.dto.CategoryResponse;
import com.campusflow.category.service.CategoryService;
import com.campusflow.common.exception.ApiException;
import com.campusflow.item.entity.ItemCondition;
import com.campusflow.moderation.service.ContentFilter;
import com.campusflow.storage.ImageProcessor;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * "✨ Gợi ý bằng AI" on the listing form. The model only suggests: every value is checked here
 * (known category, valid condition, length limits, keyword filter) and the student still edits and
 * submits the form themselves. Photos are re-encoded and shrunk first, which also removes their
 * metadata such as the GPS location, so only the picture itself leaves the server.
 */
@Service
public class AiSuggestionService {

    static final int MAX_TITLE = 120;
    static final int MAX_DESCRIPTION = 1500;
    private static final int PHOTO_SIDE = 1024;

    private final ObjectProvider<ListingAssistant> assistant;
    private final CategoryService categoryService;
    private final ContentFilter contentFilter;
    private final ImageProcessor imageProcessor;

    public AiSuggestionService(ObjectProvider<ListingAssistant> assistant, CategoryService categoryService,
            ContentFilter contentFilter, ImageProcessor imageProcessor) {
        this.assistant = assistant;
        this.categoryService = categoryService;
        this.contentFilter = contentFilter;
        this.imageProcessor = imageProcessor;
    }

    public record AiStatus(boolean enabled) {
    }

    /** @param categoryId null when the suggested category is not one of ours */
    public record AiSuggestion(Long categoryId, String categoryName, ItemCondition condition, String title,
            String description) {
    }

    public AiStatus status() {
        return new AiStatus(assistant.getIfAvailable() != null);
    }

    public AiSuggestion suggest(String title, MultipartFile photo) {
        ListingAssistant ai = assistant.getIfAvailable();
        if (ai == null) {
            throw new AiUnavailableException("AI suggestions are not enabled on this server");
        }
        String cleanTitle = title == null ? "" : title.strip();
        if (cleanTitle.length() < 3 || cleanTitle.length() > 200) {
            throw ApiException.badRequest("Write a title of 3 to 200 characters first");
        }
        // Prohibited words never leave the server
        contentFilter.screen(cleanTitle);

        Photo prepared = null;
        if (photo != null && !photo.isEmpty()) {
            ImageProcessor.ProcessedImage image = imageProcessor.processSingle(photo, PHOTO_SIDE);
            prepared = new Photo(image.content(), "png".equals(image.extension()) ? "image/png" : "image/jpeg");
        }

        List<CategoryResponse> categories = categoryService.findAll();
        ListingDraft draft = ai.draft(cleanTitle,
                categories.stream().map(category -> new CategoryOption(category.slug(), category.name())).toList(), prepared);

        Optional<CategoryResponse> category = categories.stream()
                .filter(candidate -> candidate.slug().equals(draft.categorySlug()))
                .findFirst();
        String suggestedTitle = limit(draft.title(), MAX_TITLE);
        String description = limit(draft.description(), MAX_DESCRIPTION);
        // The suggestion goes through the same filter as what the student will publish
        contentFilter.screen(suggestedTitle, description);
        return new AiSuggestion(
                category.map(CategoryResponse::id).orElse(null),
                category.map(CategoryResponse::name).orElse(null),
                parseCondition(draft.condition()),
                suggestedTitle.isEmpty() ? cleanTitle : suggestedTitle,
                description);
    }

    static ItemCondition parseCondition(String value) {
        if (value == null) {
            return null;
        }
        try {
            return ItemCondition.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String limit(String text, int max) {
        if (text == null) {
            return "";
        }
        String stripped = text.strip();
        return stripped.length() <= max ? stripped : stripped.substring(0, max).strip();
    }
}
