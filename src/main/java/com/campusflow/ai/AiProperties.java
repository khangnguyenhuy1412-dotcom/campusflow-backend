package com.campusflow.ai;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional AI help for writing listings.
 *
 * @param apiKey  Anthropic API key; the feature is off when blank (the key is never sent to the web app)
 * @param model   Claude model id
 * @param timeout how long one suggestion may take before the student is told to fill the form by hand
 */
@ConfigurationProperties(prefix = "app.ai")
public record AiProperties(String apiKey, String model, Duration timeout) {

    public boolean enabled() {
        return apiKey != null && !apiKey.isBlank();
    }
}
