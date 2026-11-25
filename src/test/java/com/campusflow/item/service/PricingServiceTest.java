package com.campusflow.item.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class PricingServiceTest {

    private static List<BigDecimal> prices(long... values) {
        return java.util.Arrays.stream(values).mapToObj(BigDecimal::valueOf).sorted().toList();
    }

    @Test
    void percentilesInterpolateAndRoundToThousands() {
        List<BigDecimal> sorted = prices(100_000, 150_000, 200_000, 260_000);
        assertThat(PricingService.percentile(sorted, 0.5)).isEqualByComparingTo("175000");
        assertThat(PricingService.percentile(sorted, 0.25)).isEqualByComparingTo("138000");
        assertThat(PricingService.percentile(sorted, 0)).isEqualByComparingTo("100000");
        assertThat(PricingService.percentile(sorted, 1)).isEqualByComparingTo("260000");
    }

    @Test
    void oneAbsurdPriceDoesNotMoveTheMedianMuch() {
        List<BigDecimal> sorted = prices(50_000, 55_000, 60_000, 65_000, 9_000_000);
        assertThat(PricingService.percentile(sorted, 0.5)).isEqualByComparingTo("60000");
    }

    @Test
    void titleWordsIgnoreAccentsCaseAndFillerWords() {
        assertThat(PricingService.words("Bán Giáo Trình Giải Tích 1 - còn mới"))
                .containsExactlyInAnyOrder("giao", "trinh", "giai", "tich");
        assertThat(PricingService.words("Đèn học LED")).containsExactlyInAnyOrder("den", "hoc", "led");
    }
}
