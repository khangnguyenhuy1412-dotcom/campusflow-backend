package com.campusflow.wallet;

import com.campusflow.common.web.CurrentUserId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class WalletController {
    private static final String MINE = "/api/users/me/wallet";
    private static final String ADMIN = "/api/admin/finance";
    private final WalletQueries queries;
    private final WalletService service;
    private final FinanceAudit audit;

    @GetMapping(ADMIN + "/audit")
    public FinanceAudit.Report audit(@CurrentUserId Long actor, @RequestParam(defaultValue="") String search,
            @RequestParam(defaultValue="ALL") FinanceAudit.Filter filter, @RequestParam(defaultValue="0") int page) {
        return audit.report(actor,search,filter,page);
    }

    @GetMapping(ADMIN + "/audit/{source}/{id}")
    public java.util.List<FinanceAudit.Entry> timeline(@CurrentUserId Long actor,
            @PathVariable FinanceAudit.Source source, @PathVariable long id, @RequestParam(defaultValue="0") int page) {
        return audit.timeline(actor,source,id,page);
    }

    @GetMapping(MINE)
    public WalletQueries.Member member(@CurrentUserId Long user, @RequestParam(defaultValue="0") int page) {
        return queries.member(user,page);
    }

    @PostMapping(MINE + "/demo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void demo(@CurrentUserId Long user) {
        service.demo(user);
    }

    @PostMapping(MINE + "/banks")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void add(@CurrentUserId Long user, @RequestBody WalletService.BankInput bank) {
        service.saveBank(user,null,bank);
    }

    @PutMapping(MINE + "/banks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void edit(@CurrentUserId Long user, @PathVariable long id, @RequestBody WalletService.BankInput bank) {
        service.saveBank(user,id,bank);
    }

    @PostMapping(MINE + "/banks/{id}/default")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void prefer(@CurrentUserId Long user, @PathVariable long id) {
        service.changeBank(user,id,false);
    }

    @DeleteMapping(MINE + "/banks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUserId Long user, @PathVariable long id) {
        service.changeBank(user,id,true);
    }

    public record WithdrawalInput(long bankId, String amount, java.util.UUID key) {}

    @PostMapping(MINE + "/withdrawals")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void request(@CurrentUserId Long user, @RequestBody WithdrawalInput request) {
        if (request.amount() == null || !request.amount().matches("[1-9][0-9]{0,15}"))
            throw com.campusflow.common.exception.ApiException.badRequest("Nhập số tiền nguyên dương.");
        service.request(user,new WalletService.Request(request.bankId(), Long.parseLong(request.amount()),request.key()));
    }

    @PostMapping(MINE + "/withdrawals/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@CurrentUserId Long user, @PathVariable long id) {
        service.cancel(user,id);
    }

    @GetMapping(ADMIN)
    public WalletQueries.Dashboard dashboard(@CurrentUserId Long user, @RequestParam(required=false) Long userId,
            @RequestParam(required=false) String state, @RequestParam(defaultValue="0") int page) {
        return queries.admin(user,userId,state,page);
    }

    @PostMapping(ADMIN + "/withdrawals/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void process(@CurrentUserId Long user, @PathVariable long id, @RequestBody WalletService.Decision decision) {
        service.decide(user,id,decision);
    }
}
