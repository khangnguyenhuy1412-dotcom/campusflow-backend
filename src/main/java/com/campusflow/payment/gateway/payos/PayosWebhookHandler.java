package com.campusflow.payment.gateway.payos;

import com.campusflow.payment.gateway.GatewayReceipt;
import com.campusflow.payment.service.PaymentService;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Checks a payOS webhook and hands the payment to PaymentService. Nothing in the body is trusted
 * before the HMAC signature over "data" matches our checksum key: anyone can POST to the URL.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PayosWebhookHandler {

    private final PayosProperties properties;
    private final PaymentService paymentService;

    /** @return false when the signature is wrong (the caller answers 400 and nothing changes) */
    public boolean handle(JsonNode body) {
        JsonNode data = body == null ? null : body.path("data");
        if (!properties.configured() || data == null
                || !PayosSignature.matches(data, body.path("signature").asString(""), properties.checksumKey())) {
            log.warn("Rejected a payOS webhook with a missing or wrong signature");
            return false;
        }
        boolean paid = body.path("success").asBoolean(false) && "00".equals(data.path("code").asString(""));
        long orderCode = data.path("orderCode").asLong(0);
        if (!paid || orderCode <= 0) {
            log.info("payOS webhook for order {} is not a successful payment; ignored", orderCode);
            return true;
        }
        paymentService.recordGatewayPayment(orderCode, new GatewayReceipt(
                BigDecimal.valueOf(data.path("amount").asLong()),
                data.path("reference").asString(null),
                PayosPaymentGateway.parseTime(data.path("transactionDateTime").asString(null))));
        return true;
    }
}
