package com.campusflow.insight;

import java.time.Instant;
import java.util.Map;

/**
 * An AI note shown next to the facts it was written from. The facts are always returned, even when AI
 * is off, so people can judge for themselves; the note only informs, people decide.
 *
 * @param text         the AI note in Vietnamese, or null when AI is off on this server
 * @param facts        the raw facts the note is based on
 * @param aiAvailable  false when the server has no AI key (the page then shows only the facts)
 * @param generatedAt  when the note was written (it is reused until the facts change)
 */
public record AiInsightResponse(String text, Map<String, Object> facts, boolean aiAvailable, Instant generatedAt) {
}
