package com.campusflow.moderation.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.moderation.dto.BannedKeywordRequest;
import com.campusflow.moderation.dto.BannedKeywordResponse;
import com.campusflow.moderation.service.BannedKeywordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Admin: words that are blocked (BLOCK) or sent to the moderators (FLAG) in listings, wanted posts, comments and reviews. */
@Tag(name = "Admin: banned keywords", description = "Automatic content filter")
@RestController
@RequestMapping("/api/admin/banned-keywords")
@RequiredArgsConstructor
public class BannedKeywordController {

    private final BannedKeywordService keywordService;

    @Operation(summary = "The keyword list")
    @GetMapping
    public List<BannedKeywordResponse> list() {
        return keywordService.list();
    }

    @Operation(summary = "Add a keyword; multi-word phrases also match without accents")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BannedKeywordResponse add(@CurrentUserId Long adminId, @Valid @RequestBody BannedKeywordRequest request) {
        return keywordService.add(adminId, request);
    }

    @Operation(summary = "Remove a keyword")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUserId Long adminId, @PathVariable Long id) {
        keywordService.delete(adminId, id);
    }
}
