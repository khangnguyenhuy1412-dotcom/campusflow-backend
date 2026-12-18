package com.campusflow.leaderboard;

import com.campusflow.common.web.CurrentUserId;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class RewardController {
    private final RewardService rewards;
    private final RewardPeriods periods;

    @GetMapping("/api/rewards/profile/{id}")
    public List<String> profile(@PathVariable long id) { return rewards.profile(id); }

    @GetMapping("/api/rewards/showcase")
    public List<RewardService.Promotion> showcase(@CurrentUserId(required=false) Long user) {
        return rewards.showcase(user);
    }

    @GetMapping("/api/users/me/rewards")
    public RewardService.Wallet wallet(@CurrentUserId Long user) { return rewards.wallet(user); }

    @PostMapping("/api/users/me/rewards/redeem")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void redeem(@CurrentUserId Long user,@RequestParam String code,@RequestParam int price,@RequestParam UUID key) {
        rewards.redeem(user,code,price,key);
    }

    @PostMapping("/api/users/me/rewards/{id}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void use(@CurrentUserId Long user,@PathVariable long id,@RequestParam String action,
                    @RequestParam(required=false) Long item) {
        rewards.use(user,id,action,item);
    }

    @GetMapping("/api/admin/rewards")
    public RewardPeriods.Preview preview(@RequestParam(required=false) LocalDate week) { return periods.preview(week); }

    @GetMapping("/api/admin/rewards/history")
    public List<RewardService.Grant> history(@RequestParam(defaultValue="0") int page) { return rewards.history(page); }

    @PostMapping("/api/admin/rewards/approve")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void approve(@CurrentUserId Long actor,@RequestParam LocalDate week,@RequestParam String hash) {
        periods.approve(actor,week,hash);
    }

    @PutMapping("/api/admin/rewards/catalog/{code}")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void configure(@PathVariable String code,@RequestParam int cost,@RequestParam int days,@RequestParam boolean enabled,@RequestParam int minPartners) {
        rewards.configure(code,cost,days,enabled,minPartners);
    }

    public record Reason(String reason) {}

    @PostMapping("/api/admin/rewards/{id}/revoke")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void revoke(@CurrentUserId Long actor,@PathVariable long id,@RequestBody Reason request) {
        rewards.revoke(actor,id,request.reason());
    }
}
