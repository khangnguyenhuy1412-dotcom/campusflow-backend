package com.campusflow.ai;

import java.util.List;

/** Suggests listing details from a title and an optional photo. Implemented with Claude; replaced by a stub in tests. */
public interface ListingAssistant {

    /** A category the model may choose from. */
    record CategoryOption(String slug, String name) {
    }

    /** A photo already re-encoded by the server (metadata removed). */
    record Photo(byte[] content, String mediaType) {
    }

    /**
     * @throws AiUnavailableException when the AI service fails or declines; the student then fills the form by hand
     */
    ListingDraft draft(String title, List<CategoryOption> categories, Photo photo);
}
