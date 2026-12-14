package com.campusflow.payment.gateway.payos;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Thin client for the payOS merchant API (https://payos.vn/docs/api/). Every call sends the
 * channel's client id and API key; bodies are read as text and parsed here, so a payOS error page
 * never reaches the rest of the app as a half-parsed object.
 */
@Slf4j
@Component
public class PayosClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final PayosProperties properties;
    private final JsonMapper jsonMapper;
    private final RestClient http;

    public PayosClient(PayosProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
        requestFactory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder()
                .baseUrl(properties.baseUrl() == null ? "https://api-merchant.payos.vn" : properties.baseUrl())
                .requestFactory(requestFactory)
                // payOS sits behind Cloudflare, which refuses some default client user agents (error 1010)
                .defaultHeader("User-Agent", "campusflow-backend")
                .defaultHeader("x-client-id", Objects.toString(properties.clientId(), ""))
                .defaultHeader("x-api-key", Objects.toString(properties.apiKey(), ""))
                .build();
    }

    /** A payment link the buyer pays through (VietQR on payOS's hosted page). */
    public record Link(String checkoutUrl, String paymentLinkId, String qrCode) {
    }

    /** One bank transfer payOS matched to a link. */
    public record Transaction(long amount, String reference, String transactionDateTime) {
    }

    /** State of a link on payOS: PENDING, PROCESSING, PAID, CANCELLED, EXPIRED... */
    public record PaymentInfo(String status, long amount, long amountPaid, List<Transaction> transactions) {
    }

    /**
     * POST /v2/payment-requests. The description shows on the buyer's bank transfer; payOS allows
     * only 9 characters for accounts not linked through payOS, so callers keep it that short.
     */
    public Link createLink(long orderCode, long amount, String description, String returnUrl, String cancelUrl,
            long expiresAtEpochSecond) {
        String signature = PayosSignature.forPaymentRequest(amount, cancelUrl, description, orderCode, returnUrl,
                properties.checksumKey());
        Map<String, Object> body = Map.of(
                "orderCode", orderCode,
                "amount", amount,
                "description", description,
                "returnUrl", returnUrl,
                "cancelUrl", cancelUrl,
                "expiredAt", expiresAtEpochSecond,
                "signature", signature);
        JsonNode data = call("create payment link " + orderCode,
                () -> http.post().uri("/v2/payment-requests").contentType(MediaType.APPLICATION_JSON)
                        .body(jsonMapper.writeValueAsString(body)).retrieve().body(String.class));
        String checkoutUrl = data.path("checkoutUrl").asString("");
        if (checkoutUrl.isBlank()) {
            throw new PayosException("payOS returned no checkout URL for order " + orderCode);
        }
        return new Link(checkoutUrl, data.path("paymentLinkId").asString(null), data.path("qrCode").asString(null));
    }

    /** GET /v2/payment-requests/{orderCode}: whether the buyer's transfer has arrived. */
    public PaymentInfo paymentInfo(long orderCode) {
        JsonNode data = call("get payment " + orderCode,
                () -> http.get().uri("/v2/payment-requests/{id}", orderCode).retrieve().body(String.class));
        List<Transaction> transactions = new ArrayList<>();
        for (JsonNode transaction : data.path("transactions")) {
            transactions.add(new Transaction(transaction.path("amount").asLong(),
                    transaction.path("reference").asString(null),
                    transaction.path("transactionDateTime").asString(null)));
        }
        return new PaymentInfo(data.path("status").asString(""), data.path("amount").asLong(),
                data.path("amountPaid").asLong(), transactions);
    }

    /** POST /v2/payment-requests/{orderCode}/cancel: the link can no longer be paid. */
    public void cancel(long orderCode, String reason) {
        call("cancel payment " + orderCode,
                () -> http.post().uri("/v2/payment-requests/{id}/cancel", orderCode).contentType(MediaType.APPLICATION_JSON)
                        .body(jsonMapper.writeValueAsString(Map.of("cancellationReason", reason)))
                        .retrieve().body(String.class));
    }

    /** Runs a call and returns its "data"; payOS answers HTTP 200 with code "00" on success. */
    private JsonNode call(String what, ResponseSupplier request) {
        if (!properties.configured()) {
            throw new PayosException("payOS keys are not configured");
        }
        String raw;
        try {
            raw = request.get();
        } catch (RestClientException e) {
            log.warn("payOS {} failed: {}", what, e.getMessage());
            throw new PayosException("payOS is not reachable", e);
        }
        JsonNode response = jsonMapper.readTree(raw == null ? "{}" : raw);
        if (!"00".equals(response.path("code").asString(""))) {
            // desc is payOS's own message (Vietnamese), safe to log; it never contains the keys
            log.warn("payOS {} rejected: code={} desc={}", what, response.path("code").asString(""),
                    response.path("desc").asString(""));
            throw new PayosException("payOS rejected the request: " + response.path("desc").asString(""));
        }
        return response.path("data");
    }

    @FunctionalInterface
    private interface ResponseSupplier {
        String get();
    }
}
