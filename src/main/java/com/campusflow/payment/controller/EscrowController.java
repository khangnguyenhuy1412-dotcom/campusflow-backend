package com.campusflow.payment.controller;

import com.campusflow.common.web.CurrentUserId;
import com.campusflow.payment.service.EscrowService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class EscrowController {
    private final EscrowService escrow;

    @GetMapping("/api/payments/{ref}/qr")
    public Map<String,String> qr(@CurrentUserId Long user,@PathVariable String ref) {
        return Map.of("image",escrow.qr(user,ref));
    }

    @PostMapping("/api/payments/{ref}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void report(@CurrentUserId Long user,@PathVariable String ref,@RequestParam(required=false) Long receipt) {
        escrow.report(user,ref,receipt);
    }

    @GetMapping("/api/admin/finance/escrows")
    public List<EscrowService.Row> list(@CurrentUserId Long user,@RequestParam(required=false) String state,
                                        @RequestParam(defaultValue="0") int page) {
        return escrow.list(user,state,page);
    }

    @PostMapping("/api/admin/finance/escrows/{ref}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void check(@CurrentUserId Long user,@PathVariable String ref,@RequestBody EscrowService.Check input) {
        escrow.check(user,ref,input);
    }
}
