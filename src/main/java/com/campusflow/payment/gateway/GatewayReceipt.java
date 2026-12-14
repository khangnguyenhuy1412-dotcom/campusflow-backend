package com.campusflow.payment.gateway;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Money the provider says it received for a payment.
 *
 * @param amount    what actually arrived (may differ from what was asked if the buyer edited the transfer)
 * @param reference the bank transaction reference, for support and reconciliation
 * @param paidAt    when the transfer happened
 */
public record GatewayReceipt(BigDecimal amount, String reference, Instant paidAt) {
}
