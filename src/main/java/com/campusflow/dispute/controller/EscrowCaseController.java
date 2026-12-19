package com.campusflow.dispute.controller;

import com.campusflow.common.exception.ApiException;
import com.campusflow.common.web.CurrentUserId;
import com.campusflow.dispute.service.EscrowCaseQueries;
import com.campusflow.dispute.service.EscrowCaseService;
import com.campusflow.dispute.service.EscrowCaseService.Command;
import com.campusflow.dispute.service.EscrowCaseService.Reply;
import com.campusflow.dispute.service.EscrowCaseService.Result;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class EscrowCaseController {
    private final EscrowCaseQueries queries;
    private final EscrowCaseService cases;
    private static final String STAFF="/api/moderation/escrow-cases";
    private static final String PARTY="/api/exchange-requests/{id}/escrow-case";

    @GetMapping(STAFF)
    public EscrowCaseQueries.Queue queue(@CurrentUserId Long actor, @RequestParam(defaultValue="0") int page,
                                         @RequestParam(defaultValue="false") boolean closed) {
        return queries.queue(actor,page,closed);
    }

    private ResponseEntity<EscrowCaseQueries.Detail> result(long id, long actor, boolean staff) {
        var detail=queries.detail(id,actor,staff);
        return detail==null ? ResponseEntity.noContent().build()
                : ResponseEntity.ok(detail);
    }

    @GetMapping(STAFF+"/{id}")
    public ResponseEntity<EscrowCaseQueries.Detail> detail(@CurrentUserId Long actor, @PathVariable long id) {
        return result(id,actor,true);
    }

    @PostMapping(STAFF+"/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@CurrentUserId Long actor, @PathVariable long id, @RequestBody Command input) {
        cases.staff(id,actor,input);
    }

    @GetMapping(PARTY)
    public ResponseEntity<EscrowCaseQueries.Detail> mine(@CurrentUserId Long actor, @PathVariable long id) {
        return result(id,actor,false);
    }

    @PostMapping(PARTY)
    public Result reply(@CurrentUserId Long actor, @PathVariable long id, @RequestBody Reply input) {
        Result result=cases.party(id,actor,input);
        if (result.invalid()) throw ApiException.badRequest("Mã trả hàng không đúng. Sau 5 lần sai cần mã mới.");
        return result;
    }
}
