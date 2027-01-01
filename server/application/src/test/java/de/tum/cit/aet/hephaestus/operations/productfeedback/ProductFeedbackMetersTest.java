package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ProductFeedbackMetersTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ProductFeedbackMeters meters = new ProductFeedbackMeters(registry);

    private double refused() {
        var counter = registry.find(ProductFeedbackMetrics.STEPS)
                .tags("step", "transition", "outcome", "refused")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldCountARefusedMoveUnderTheTagsTheAlertReads() {
        meters.failed(new FilingLifecycle.IllegalTransition(
                UUID.randomUUID(), FilingState.HANDED_OVER, FilingLifecycle.Event.DRAFT_ENDED));

        assertThat(refused()).isEqualTo(1);
    }

    @Test
    void shouldStartBothAlertsOfThePrivateRepositoryAtZero() {
        assertThat(registry.get(ProductFeedbackMetrics.STEPS)
                        .tag("step", "private_repository")
                        .counters())
                .extracting(counter -> counter.getId().getTag("outcome"), Counter::count)
                .containsExactlyInAnyOrder(tuple("not_withdrawn", 0.0), tuple("another_repository", 0.0));
    }

    @Test
    void shouldLeaveAnOutageOutOfThatCount() {
        meters.failed(new IllegalStateException("the database is gone"));

        assertThat(refused()).isZero();
    }
}
