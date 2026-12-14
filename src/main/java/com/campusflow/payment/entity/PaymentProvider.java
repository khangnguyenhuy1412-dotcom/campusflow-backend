package com.campusflow.payment.entity;

/** Payment gateways: a simulator for demos (no money moves) and payOS (VietQR bank transfer, real money). */
public enum PaymentProvider {
    MOCK,
    PAYOS
}
