package com.campusflow.payment.entity;

/**
 * Payment gateways. Only a simulated gateway exists for the thesis demo; a real one (VNPay,
 * MoMo) needs a merchant account and would be added as another {@code PaymentGateway}.
 */
public enum PaymentProvider {
    MOCK
}
