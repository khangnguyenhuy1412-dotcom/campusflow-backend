package com.campusflow.leaderboard;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.leaderboard.LeaderboardService.Award;
import com.campusflow.leaderboard.LeaderboardService.Board;
import com.campusflow.leaderboard.LeaderboardService.Period;
import com.campusflow.leaderboard.LeaderboardService.Result;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/leaderboard")
@RequiredArgsConstructor
public class LeaderboardController {
    private final LeaderboardService service;

    @GetMapping
    public ResponseEntity<Result> board(@RequestParam(defaultValue = "ACTIVE") Board board,
            @RequestParam(defaultValue = "WEEK") Period period, @RequestParam(required = false) Long universityId,
            @RequestParam(defaultValue = "10") int limit, @CurrentUserId(required = false) Long viewer) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.board(board, period, universityId, limit, viewer));
    }

    @GetMapping("/titles")
    public List<Award> titles(@RequestParam Long userId) {
        return service.titles(userId);
    }
}
