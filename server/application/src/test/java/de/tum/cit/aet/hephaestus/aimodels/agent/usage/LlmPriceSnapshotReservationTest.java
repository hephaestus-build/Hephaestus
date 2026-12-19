package de.tum.cit.aet.hephaestus.aimodels.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.integration.core.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** What a scan reserves before it queues a file: input at its dearest rate, never an unknown price reported as free. */
class LlmPriceSnapshotReservationTest extends BaseUnitTest {

    @Test
    void shouldReserveInputAtTheDearestRateCacheRatesIncluded() {
        var price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                1L,
                null,
                new BigDecimal("2"),
                new BigDecimal("4"),
                new BigDecimal("1"),
                new BigDecimal("8"));

        assertThat(price.reservation(1_000_000, 500_000))
                .hasValueSatisfying(cost -> assertThat(cost).isEqualByComparingTo("10"));
    }

    @Test
    void shouldReserveInputAtTheCacheReadRateWhenItIsTheDearest() {
        var price = new LlmPriceSnapshot(
                UsageFundingSource.WORKSPACE,
                UsagePricingState.PRICED,
                null,
                3L,
                new BigDecimal("1"),
                new BigDecimal("1"),
                new BigDecimal("5"),
                new BigDecimal("2"));

        assertThat(price.reservation(1_000_000, 0))
                .hasValueSatisfying(cost -> assertThat(cost).isEqualByComparingTo("5"));
    }

    @Test
    void shouldReserveAMissingRateAsZeroWhenTheModelIsPriced() {
        var price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE, UsagePricingState.PRICED, 1L, null, null, BigDecimal.ONE, null, null);

        assertThat(price.reservation(1_000_000, 1_000_000))
                .hasValueSatisfying(cost -> assertThat(cost).isEqualByComparingTo("1"));
    }

    @Test
    void shouldReserveNothingWhenTheModelIsUnpriced() {
        assertThat(LlmPriceSnapshot.unpricedInstance().reservation(1, 1)).isEmpty();
    }

    @Test
    void shouldReserveZeroWhenTheModelIsFree() {
        var price = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE, null, null, null, null, null, null);

        assertThat(price.reservation(1_000_000, 1_000_000))
                .hasValueSatisfying(cost -> assertThat(cost).isZero());
    }
}
