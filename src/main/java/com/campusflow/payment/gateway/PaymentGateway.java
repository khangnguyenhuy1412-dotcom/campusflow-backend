package com.campusflow.payment.gateway;

import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;

/**
 * A payment provider. A real gateway (VNPay, MoMo) builds a signed redirect URL here and reports
 * the result through a signed callback that PaymentService verifies; the simulated gateway sends
 * the buyer to a page of this app instead.
 */
public interface PaymentGateway {

    PaymentProvider provider();

    /** Where the buyer is sent to pay (absolute URL, or a path of the web app for the simulator). */
    String checkoutUrl(Payment payment);
}
