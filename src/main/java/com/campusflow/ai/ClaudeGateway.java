package com.campusflow.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * One place that talks to the Claude Messages API for the chat assistant and the staff helpers.
 * Only exists when {@code ANTHROPIC_API_KEY} is configured; callers treat a missing gateway as
 * "AI is off". API failures become {@link AiUnavailableException} (503), never a stack trace.
 */
@Slf4j
@Component
@ConditionalOnExpression("!'${app.ai.api-key:}'.isBlank()")
public class ClaudeGateway {

    private final AnthropicClient client;
    private final AiProperties properties;

    public ClaudeGateway(AiProperties properties) {
        this.properties = properties;
        this.client = AnthropicOkHttpClient.builder()
                .apiKey(properties.apiKey())
                .timeout(properties.timeout())
                .maxRetries(1)
                .build();
    }

    /** A request builder preset with the chat model and low effort: short answers, quickly. */
    public MessageCreateParams.Builder chatRequest(String systemPrompt, long maxTokens) {
        return MessageCreateParams.builder()
                .model(properties.chatModel())
                .maxTokens(maxTokens)
                .system(systemPrompt)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build());
    }

    public Message send(MessageCreateParams params) {
        try {
            Message response = client.messages().create(params);
            if (response.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
                throw new AiUnavailableException("The AI declined to answer this");
            }
            return response;
        } catch (AnthropicException e) {
            log.warn("Claude request failed: {}", e.getMessage());
            throw new AiUnavailableException("The AI assistant is unavailable right now; please try again later");
        }
    }

    /** One plain-text answer, e.g. a summary or a draft. */
    public String complete(String systemPrompt, String userText, long maxTokens) {
        Message response = send(chatRequest(systemPrompt, maxTokens).addUserMessage(userText).build());
        return textOf(response);
    }

    public static String textOf(Message response) {
        StringBuilder text = new StringBuilder();
        response.content().forEach(block -> block.text().ifPresent(part -> text.append(part.text())));
        return text.toString().strip();
    }
}
