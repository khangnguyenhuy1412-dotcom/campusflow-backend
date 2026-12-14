package com.campusflow.payment.gateway;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;
import org.springframework.stereotype.Component;

/**
 * Simulated gateway for the demo: the "bank page" is /payments/{txnRef} in the web app, where the
 * buyer chooses success or failure. No money moves. Disable it with PAYMENT_MOCK_ENABLED=false.
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.MOCK;
    }

    @Override
    public void open(Payment payment) {
        payment.setCheckoutUrl("/payments/" + payment.getTxnRef());
    }
}
