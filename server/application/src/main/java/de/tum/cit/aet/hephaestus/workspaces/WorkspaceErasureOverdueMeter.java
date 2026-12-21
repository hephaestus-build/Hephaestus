package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Measures how long the closed workspace whose erasure date passed longest ago has waited past it. The provider's daily
 * erasure keeps a workspace while it cannot confirm that the app is gone, so a lasting wait is a promised erasure that
 * did not happen. Every replica measures, so the gauge does not depend on which replica erases.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic(
        "One earliest erasure date over all closed workspaces for an operator gauge, with no workspace content")
public class WorkspaceErasureOverdueMeter {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceErasureOverdueMeter.class);

    private final WorkspaceRepository workspaces;

    /** Seconds past the earliest passed erasure date; NaN when no erasure date has passed. */
    private final AtomicReference<Double> overdueSeconds = new AtomicReference<>(Double.NaN);

    public WorkspaceErasureOverdueMeter(WorkspaceRepository workspaces, MeterRegistry meterRegistry) {
        this.workspaces = workspaces;
        Gauge.builder(WorkspaceMetrics.WORKSPACE_ERASURE_OVERDUE, overdueSeconds, AtomicReference::get)
                .description("How long the closed workspace whose erasure date passed longest ago has waited past it")
                .baseUnit("seconds")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void measure() {
        Instant now = Instant.now();
        try {
            overdueSeconds.set(workspaces
                    .findEarliestErasureDate()
                    .filter(eraseAfter -> !eraseAfter.isAfter(now))
                    .map(eraseAfter ->
                            (double) Duration.between(eraseAfter, now).toSeconds())
                    .orElse(Double.NaN));
        } catch (RuntimeException e) {
            // Keep the last value: a database blip must not read as "no erasure is overdue".
            log.warn(
                    "Closed workspace erasure measurement failed, keeping last value: errorType={}",
                    e.getClass().getName());
        }
    }
}
