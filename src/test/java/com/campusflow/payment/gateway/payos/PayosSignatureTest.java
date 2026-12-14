package com.campusflow.payment.gateway.payos;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Expected signatures were computed independently (Python hmac/hashlib) from payOS's documented rules. */
class PayosSignatureTest {

    private static final String KEY = "test-checksum-key";
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    /** The webhook sample from payOS's docs, with two null fields. */
    private static final String WEBHOOK_DATA = """
            {"orderCode":123,"amount":3000,"description":"VQRIO123","accountNumber":"12345678",
             "reference":"TF230204212323","transactionDateTime":"2023-02-04 18:25:00","currency":"VND",
             "paymentLinkId":"124c33293c43417ab7879e14c8d9eb18","code":"00","desc":"Thành công",
             "counterAccountBankId":"","counterAccountBankName":"","counterAccountName":null,
             "counterAccountNumber":null,"virtualAccountName":"","virtualAccountNumber":""}
            """;

    @Test
    void paymentRequestSignsTheFiveFieldsAlphabetically() {
        String url = "http://localhost:5173/payments/CFABC";
        assertThat(PayosSignature.forPaymentRequest(2000, url, "CF9012345", 123456789012345L, url, KEY))
                .isEqualTo("88fda1d365f09fe87269610c36090bd40539ac1492b439d569da9bd1d6ac4fad");
    }

    @Test
    void webhookDataIsSortedWithNullsAsEmptyStrings() {
        JsonNode data = jsonMapper.readTree(WEBHOOK_DATA);
        assertThat(PayosSignature.canonical(data)).isEqualTo(
                "accountNumber=12345678&amount=3000&code=00&counterAccountBankId=&counterAccountBankName="
                        + "&counterAccountName=&counterAccountNumber=&currency=VND&desc=Thành công&description=VQRIO123"
                        + "&orderCode=123&paymentLinkId=124c33293c43417ab7879e14c8d9eb18&reference=TF230204212323"
                        + "&transactionDateTime=2023-02-04 18:25:00&virtualAccountName=&virtualAccountNumber=");
        assertThat(PayosSignature.forData(data, KEY))
                .isEqualTo("15cd38e52473536ad13caec70a9d5fd6446d63812d84e3ab2af193feb5dded64");
    }

    @Test
    void onlyTheExactSignatureForTheSameDataMatches() {
        JsonNode data = jsonMapper.readTree(WEBHOOK_DATA);
        String signature = "15cd38e52473536ad13caec70a9d5fd6446d63812d84e3ab2af193feb5dded64";
        assertThat(PayosSignature.matches(data, signature, KEY)).isTrue();
        assertThat(PayosSignature.matches(data, signature.toUpperCase(), KEY)).isTrue();

        assertThat(PayosSignature.matches(data, signature, "another-key")).isFalse();
        assertThat(PayosSignature.matches(data, "", KEY)).isFalse();
        assertThat(PayosSignature.matches(data, null, KEY)).isFalse();
        // Changing the amount invalidates the signature
        JsonNode tampered = jsonMapper.readTree(WEBHOOK_DATA.replace("\"amount\":3000", "\"amount\":3"));
        assertThat(PayosSignature.matches(tampered, signature, KEY)).isFalse();
    }

    @Test
    void descriptionFitsPayosNineCharacterLimit() {
        assertThat(PayosPaymentGateway.description(123456789012345L)).isEqualTo("CF9012345").hasSize(9);
        assertThat(PayosPaymentGateway.description(100_000_000_000_007L)).isEqualTo("CF0000007");
    }
}
