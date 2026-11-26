package com.campusflow.chat.service;

import com.campusflow.moderation.service.ContentFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Warnings shown to the reader of a chat message. Nothing is blocked or reported: chat is private,
 * so the app only points out common scam patterns and lets the student decide.
 */
@Component
@RequiredArgsConstructor
public class ChatSafety {

    /** The text contains a word from the moderators' suspicious-words list (e.g. "chuyển khoản trước"). */
    public static final String SUSPICIOUS_WORDS = "SUSPICIOUS_WORDS";
    /** The text contains a link to another website (fake payment or login pages are a common scam). */
    public static final String EXTERNAL_LINK = "EXTERNAL_LINK";

    private static final Pattern LINK = Pattern.compile(
            "(https?://|www\\.|\\b(bit\\.ly|tinyurl\\.com|t\\.me|zalo\\.me|shorturl\\.at)\\b)", Pattern.CASE_INSENSITIVE);

    private final ContentFilter contentFilter;

    public List<String> warningsFor(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>(2);
        if (!contentFilter.inspect(text).isEmpty()) {
            warnings.add(SUSPICIOUS_WORDS);
        }
        if (LINK.matcher(text).find()) {
            warnings.add(EXTERNAL_LINK);
        }
        return warnings;
    }
}
