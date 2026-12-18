package com.campusflow.wallet;

import com.campusflow.common.web.CurrentUserId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class WalletController {
    private static final String MINE = "/api/users/me/wallet";
    private final WalletQueries queries;
    private final WalletService service;

    @GetMapping(MINE)
    public WalletQueries.Member member(@CurrentUserId Long user, @RequestParam(defaultValue="0") int page) {
        return queries.member(user,page);
    }

    @PostMapping(MINE + "/demo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void demo(@CurrentUserId Long user) {
        service.demo(user);
    }
}
