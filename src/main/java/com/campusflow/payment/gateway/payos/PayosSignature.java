package com.campusflow.payment.gateway.payos;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;

/**
 * payOS signatures: HMAC-SHA256 with the channel's checksum key over "key=value" pairs sorted by
 * key and joined with "&amp;", as a lowercase hex string (https://payos.vn/docs/tich-hop-webhook/kiem-tra-du-lieu-voi-signature/).
 */
public final class PayosSignature {

    private static final String HMAC = "HmacSHA256";

    private PayosSignature() {
    }

    /** Signature of a create-payment-link request: exactly these five fields, alphabetically. */
    public static String forPaymentRequest(long amount, String cancelUrl, String description, long orderCode,
            String returnUrl, String checksumKey) {
        Map<String, String> fields = new TreeMap<>();
        fields.put("amount", Long.toString(amount));
        fields.put("cancelUrl", cancelUrl);
        fields.put("description", description);
        fields.put("orderCode", Long.toString(orderCode));
        fields.put("returnUrl", returnUrl);
        return hmacHex(join(fields), checksumKey);
    }

    /** Signature of a webhook's "data" object (also used for payOS responses that carry one). */
    public static String forData(JsonNode data, String checksumKey) {
        return hmacHex(canonical(data), checksumKey);
    }

    /** True when the signature payOS sent matches the data; compared in constant time. */
    public static boolean matches(JsonNode data, String signature, String checksumKey) {
        if (data == null || !data.isObject() || signature == null || signature.isBlank()) {
            return false;
        }
        byte[] expected = forData(data, checksumKey).getBytes(StandardCharsets.US_ASCII);
        byte[] actual = signature.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, actual);
    }

    /**
     * "key=value" pairs of an object sorted by key. Null (and the strings "null"/"undefined") become
     * empty; nested arrays and objects are written as JSON with their own keys sorted.
     */
    static String canonical(JsonNode data) {
        Map<String, String> fields = new TreeMap<>();
        for (Map.Entry<String, JsonNode> field : data.properties()) {
            fields.put(field.getKey(), valueOf(field.getValue()));
        }
        return join(fields);
    }

    private static String valueOf(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return "";
        }
        if (value.isContainer()) {
            return sortedJson(value);
        }
        String text = value.asString();
        return "null".equals(text) || "undefined".equals(text) ? "" : text;
    }

    private static String sortedJson(JsonNode node) {
        if (node.isObject()) {
            StringBuilder json = new StringBuilder("{");
            Map<String, JsonNode> sorted = new TreeMap<>();
            node.properties().forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
            sorted.forEach((key, child) -> {
                if (json.length() > 1) {
                    json.append(',');
                }
                json.append('"').append(escape(key)).append("\":").append(sortedJson(child));
            });
            return json.append('}').toString();
        }
        if (node.isArray()) {
            StringBuilder json = new StringBuilder("[");
            for (JsonNode child : node) {
                if (json.length() > 1) {
                    json.append(',');
                }
                json.append(sortedJson(child));
            }
            return json.append(']').toString();
        }
        return node.toString();
    }

    private static String escape(String key) {
        return key.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String join(Map<String, String> sortedFields) {
        StringBuilder joined = new StringBuilder();
        sortedFields.forEach((key, value) -> {
            if (!joined.isEmpty()) {
                joined.append('&');
            }
            joined.append(key).append('=').append(value == null ? "" : value);
        });
        return joined.toString();
    }

    static String hmacHex(String data, String key) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }
}
