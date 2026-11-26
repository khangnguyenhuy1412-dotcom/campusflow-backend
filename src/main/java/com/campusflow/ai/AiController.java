package com.campusflow.ai;

import com.campusflow.ai.AiSuggestionService.AiStatus;
import com.campusflow.ai.AiSuggestionService.AiSuggestion;
import com.campusflow.ratelimit.RateLimit;
import com.campusflow.ratelimit.RateLimitPolicy;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Optional AI help when writing a listing (verified students; off unless the server has an API key). */
@Tag(name = "AI", description = "Suggest category, condition, title and description for a listing")
@RestController
@RequiredArgsConstructor
public class AiController {

    private final AiSuggestionService aiSuggestionService;

    @Operation(summary = "Whether AI suggestions are available on this server")
    @GetMapping("/api/ai/status")
    public AiStatus status() {
        return aiSuggestionService.status();
    }

    @Operation(summary = "Suggest listing details from a title and an optional photo (10 per hour)")
    @RateLimit(policy = RateLimitPolicy.AI_SUGGESTION, key = RateLimit.Key.USER)
    @PostMapping(path = "/api/ai/listing-suggestion", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public AiSuggestion suggest(@RequestParam("title") String title,
            @RequestParam(value = "photo", required = false) MultipartFile photo) {
        return aiSuggestionService.suggest(title, photo);
    }
}
