package com.campusflow.insight;

import com.campusflow.ai.ClaudeGateway;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an AI note from a set of facts, or reuses the stored one when the facts (and the prompt) did
 * not change. Costs stay low because a listing viewed a thousand times is summarised once.
 */
@Slf4j
@Component
public class InsightCache {

    private final ObjectProvider<ClaudeGateway> gateway;
    private final AiInsightRepository repository;
    private final JsonMapper jsonMapper;

    public InsightCache(ObjectProvider<ClaudeGateway> gateway, AiInsightRepository repository, JsonMapper jsonMapper) {
        this.gateway = gateway;
        this.repository = repository;
        this.jsonMapper = jsonMapper;
    }

    public boolean aiAvailable() {
        return gateway.getIfAvailable() != null;
    }

    /** Facts plus a cached (or freshly written) note; without AI only the facts. */
    public AiInsightResponse note(String kind, Long subjectId, String systemPrompt, Map<String, Object> facts, long maxTokens) {
        ClaudeGateway claude = gateway.getIfAvailable();
        if (claude == null) {
            return new AiInsightResponse(null, facts, false, null);
        }
        String input = jsonMapper.writeValueAsString(facts);
        String hash = sha256(systemPrompt + "\n" + input);
        AiInsight stored = repository.findByKindAndSubjectId(kind, subjectId).orElse(null);
        if (stored != null && stored.getInputHash().equals(hash)) {
            return new AiInsightResponse(stored.getContent(), facts, true, stored.getCreatedAt());
        }
        String text = claude.complete(systemPrompt, "<facts>\n" + input + "\n</facts>", maxTokens);
        Instant now = Instant.now();
        AiInsight insight = stored != null ? stored
                : AiInsight.builder().kind(kind).subjectId(subjectId).build();
        insight.setInputHash(hash);
        insight.setContent(text);
        insight.setCreatedAt(now);
        try {
            repository.save(insight);
        } catch (DataIntegrityViolationException e) {
            // Someone else stored a note for the same subject at the same moment; theirs is as good as ours.
            log.debug("AI note for {} {} was stored concurrently", kind, subjectId);
        }
        return new AiInsightResponse(text, facts, true, now);
    }

    /** A note that is not stored (e.g. feedback on a draft the user is still typing). */
    public AiInsightResponse uncached(String systemPrompt, Map<String, Object> facts, long maxTokens) {
        ClaudeGateway claude = gateway.getIfAvailable();
        if (claude == null) {
            return new AiInsightResponse(null, facts, false, null);
        }
        String text = claude.complete(systemPrompt, "<facts>\n" + jsonMapper.writeValueAsString(facts) + "\n</facts>", maxTokens);
        return new AiInsightResponse(text, facts, true, Instant.now());
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
