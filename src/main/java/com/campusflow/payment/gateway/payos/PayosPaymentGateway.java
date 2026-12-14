package com.campusflow.payment.gateway.payos;

import com.campusflow.common.exception.ApiException;
import com.campusflow.payment.entity.Payment;
import com.campusflow.payment.entity.PaymentProvider;
import com.campusflow.payment.gateway.GatewayReceipt;
import com.campusflow.payment.gateway.PaymentGateway;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Real money through payOS: the buyer pays by VietQR bank transfer on payOS's hosted page and the
 * money lands in the platform's bank account, where it is held until the hand-over.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PayosPaymentGateway implements PaymentGateway {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter PAYOS_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final PayosClient client;
    private final PayosProperties properties;

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.PAYOS;
    }

    @Override
    public void open(Payment payment) {
        String returnUrl = trimSlash(properties.returnUrl()) + "/" + payment.getTxnRef();
        try {
            PayosClient.Link link = client.createLink(payment.getOrderCode(), wholeDong(payment.getAmount()),
                    description(payment.getOrderCode()), returnUrl, returnUrl,
                    payment.getExpiresAt().getEpochSecond());
            payment.setCheckoutUrl(link.checkoutUrl());
            payment.setGatewayLinkId(link.paymentLinkId());
            payment.setQrCode(link.qrCode() != null && link.qrCode().length() <= 1000 ? link.qrCode() : null);
        } catch (PayosException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The payment provider is not available right now; try again in a few minutes");
        }
    }

    @Override
    public Optional<GatewayReceipt> lookup(Payment payment) {
        PayosClient.PaymentInfo info = client.paymentInfo(payment.getOrderCode());
        if (!"PAID".equals(info.status()) || info.amountPaid() <= 0) {
            return Optional.empty();
        }
        PayosClient.Transaction last = info.transactions().isEmpty() ? null : info.transactions().getLast();
        return Optional.of(new GatewayReceipt(BigDecimal.valueOf(info.amountPaid()),
                last == null ? null : last.reference(),
                last == null ? Instant.now() : parseTime(last.transactionDateTime())));
    }

    @Override
    public void cancel(Payment payment) {
        try {
            client.cancel(payment.getOrderCode(), "Giao dịch không còn hiệu lực");
        } catch (RuntimeException e) {
            // The link also expires on its own at expiredAt; a failed cancel is only logged
            log.info("Could not cancel payOS order {}: {}", payment.getOrderCode(), e.getMessage());
        }
    }

    /** payOS times look like "2026-12-14 20:15:00" in Vietnam time. */
    public static Instant parseTime(String value) {
        if (value == null || value.isBlank()) {
            return Instant.now();
        }
        try {
            return LocalDateTime.parse(value.trim(), PAYOS_TIME).atZone(VIETNAM).toInstant();
        } catch (DateTimeParseException e) {
            return Instant.now();
        }
    }

    /** "CF" + the last 7 digits of the order code: 9 characters, payOS's limit for unlinked accounts. */
    static String description(long orderCode) {
        return "CF%07d".formatted(orderCode % 10_000_000L);
    }

    private static long wholeDong(BigDecimal amount) {
        try {
            return amount.setScale(0, java.math.RoundingMode.UNNECESSARY).longValueExact();
        } catch (ArithmeticException e) {
            throw ApiException.badRequest("The amount must be a whole number of dong");
        }
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
