package de.tum.cit.aet.hephaestus.aimodels.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class RuntimePaymentsTest {
    @Test
    void shouldSendOnlyOnceAndNeverAfterExpiry() {
        var now = Instant.EPOCH;
        assertThat(RuntimePayments.send(now, null, now.plusSeconds(5))).isTrue();
        assertThat(RuntimePayments.send(now, now, now.plusSeconds(5))).isFalse();
        assertThat(RuntimePayments.send(now, null, now)).isFalse();
    }

    @Test
    void shouldKeepTheDecisionAllowanceAndRejectUnknownPricesUnderACap() {
        assertThat(RuntimePayments.fits(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, false))
                .isFalse();
        assertThat(RuntimePayments.fits(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, true))
                .isTrue();
        assertThat(RuntimePayments.fits(BigDecimal.TEN, null, BigDecimal.ONE, true))
                .isFalse();
    }

    @Test
    void shouldCountCachedTokensOnceAndRejectImpossibleCounts() {
        var json = JsonMapper.builder().build();
        var usage = json.createObjectNode()
                .put("input", 9)
                .put("output", 3)
                .put("cached", 4)
                .put("elapsedMs", 20);
        var measured = RuntimePayments.measure(usage, 10, 5);
        assertThat(measured.inputTokens()).isEqualTo(5);
        assertThat(measured.cacheReadTokens()).isEqualTo(4);
        usage.put("cached", 10);
        assertThatThrownBy(() -> RuntimePayments.measure(usage, 10, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
