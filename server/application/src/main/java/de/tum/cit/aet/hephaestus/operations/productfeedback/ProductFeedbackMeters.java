package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics.PROMOTIONS;
import static de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics.ROUTES;
import static de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics.STEPS;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The product feedback signals. Every label comes from a closed set. A rising share of private routes other than
 * {@code opted_out} means that the gate is too strict or redaction is too weak.
 */
@Component
class ProductFeedbackMeters {
    private static final Logger log = LoggerFactory.getLogger(ProductFeedbackMeters.class);

    private final MeterRegistry registry;

    ProductFeedbackMeters(MeterRegistry registry) {
        this.registry = registry;
        // Registered at 0, so an alert on its increase sees the very first failure.
        registry.counter(STEPS, "step", "private_repository", "outcome", "not_withdrawn");
        registry.counter(STEPS, "step", "private_repository", "outcome", "another_repository");
    }

    void route(FilingRoute route, FilingReason reason) {
        registry.counter(ROUTES, "route", route.name().toLowerCase(Locale.ROOT), "reason", reason.tag())
                .increment();
    }

    void draft(String outcome) {
        registry.counter(STEPS, "step", "draft", "outcome", outcome).increment();
    }

    void step(String step, String outcome) {
        registry.counter(STEPS, "step", step, "outcome", outcome).increment();
    }

    void promotion(String outcome) {
        registry.counter(PROMOTIONS, "outcome", outcome).increment();
    }

    /** Called by a broad catch: a refused move is a defect in the code, and must not read as an outage. */
    void failed(RuntimeException failure) {
        if (failure instanceof FilingLifecycle.IllegalTransition refused) {
            step("transition", "refused");
            log.error(
                    "Product feedback refused a move: feedbackId={}, from={}, event={}",
                    refused.feedbackId(),
                    refused.from(),
                    refused.event());
        }
    }
}
