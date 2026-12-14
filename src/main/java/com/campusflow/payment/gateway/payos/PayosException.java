package com.campusflow.payment.gateway.payos;

/** payOS could not be reached or refused a request. */
public class PayosException extends RuntimeException {

    public PayosException(String message) {
        super(message);
    }

    public PayosException(String message, Throwable cause) {
        super(message, cause);
    }
}
