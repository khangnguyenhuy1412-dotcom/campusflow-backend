package com.campusflow.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

/**
 * What the model returns for a listing, as structured JSON. Every field is checked again by
 * {@link AiSuggestionService} before it reaches the student: the model only suggests.
 */
public record ListingDraft(
        @JsonPropertyDescription("Slug of the best matching category from the given list, or an empty string if none fits")
        String categorySlug,
        @JsonPropertyDescription("One of NEW, LIKE_NEW, USED, ACCEPTABLE; USED when the title and photo say nothing about condition")
        String condition,
        @JsonPropertyDescription("A clear Vietnamese listing title, at most 120 characters, keeping brand, model and edition")
        String title,
        @JsonPropertyDescription("A short, honest Vietnamese description (2-4 sentences) with placeholders like [năm mua] for facts the seller must fill in")
        String description) {
}
