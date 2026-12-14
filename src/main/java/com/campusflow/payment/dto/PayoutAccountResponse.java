package com.campusflow.payment.dto;

import com.campusflow.payment.entity.PayoutAccount;
import java.time.Instant;

/**
 * @param usableFrom transfers go to a new or changed account only from this moment on
 */
public record PayoutAccountResponse(String bankName, String accountNumber, String accountHolder, Instant updatedAt,
        Instant usableFrom) {

    public static PayoutAccountResponse from(PayoutAccount account, java.time.Duration coolingOff) {
        return new PayoutAccountResponse(account.getBankName(), account.getAccountNumber(), account.getAccountHolder(),
                account.getUpdatedAt(), account.getUpdatedAt().plus(coolingOff));
    }
}
