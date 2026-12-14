package com.campusflow.payment.gateway.payos;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * payOS payment channel ("kênh thanh toán" on my.payos.vn). All three keys are secrets: they live
 * in the server's environment (.env locally), never in the repository or the web app.
 *
 * @param clientId    x-client-id header
 * @param apiKey      x-api-key header
 * @param checksumKey HMAC-SHA256 key for request signatures and for checking webhook signatures
 * @param baseUrl     payOS merchant API, e.g. https://api-merchant.payos.vn
 * @param returnUrl   web-app page the buyer comes back to; "/{txnRef}" is appended
 */
@ConfigurationProperties(prefix = "app.payment.payos")
public record PayosProperties(String clientId, String apiKey, String checksumKey, String baseUrl, String returnUrl) {

    public boolean configured() {
        return notBlank(clientId) && notBlank(apiKey) && notBlank(checksumKey);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
