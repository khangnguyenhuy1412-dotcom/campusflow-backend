package com.campusflow.payment.gateway;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;
import java.util.Optional;

/**
 * A payment provider. {@link #open} registers the payment with the provider and fills in where
 * the buyer pays; the provider later reports the money through a signed callback (webhook) that
 * PaymentService verifies, or through {@link #lookup} when the callback has not arrived.
 */
public interface PaymentGateway {

    PaymentProvider provider();

    /** Registers a new payment and sets its checkout URL (and the provider's own ids). */
    void open(Payment payment);

    /** Asks the provider whether the buyer's money has arrived; empty while it has not. */
    default Optional<GatewayReceipt> lookup(Payment payment) {
        return Optional.empty();
    }

    /** Best effort: the checkout can no longer be paid (the attempt expired or the deal ended). */
    default void cancel(Payment payment) {
    }
}
