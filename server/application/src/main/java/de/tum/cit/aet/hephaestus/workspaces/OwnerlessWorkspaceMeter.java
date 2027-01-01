package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.metrics.WorkspaceMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts the workspaces that no active account owns, so an operator learns of one without opening the admin list. An
 * account deletion, an erasure and a block each can remove the last active owner, and none of them waits for ownership.
 * The count reads the state, so no path that ends an ownership has to report it. Every replica measures.
 *
 * <p>A closed workspace is not in the count. It takes no new members, so it can have nobody to appoint, and then no action
 * in Hephaestus would clear the alert. The admin list marks it.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@WorkspaceAgnostic("One count over all team workspaces for an operator gauge, with no workspace content")
class OwnerlessWorkspaceMeter {

    private static final Logger log = LoggerFactory.getLogger(OwnerlessWorkspaceMeter.class);

    private final WorkspaceQueryService workspaces;

    /** NaN until the first measurement. */
    private final AtomicReference<Double> ownerless = new AtomicReference<>(Double.NaN);

    OwnerlessWorkspaceMeter(WorkspaceQueryService workspaces, MeterRegistry meterRegistry) {
        this.workspaces = workspaces;
        Gauge.builder(WorkspaceMetrics.WORKSPACE_OWNERLESS, ownerless, AtomicReference::get)
                .description("Team workspaces, closed ones left out, that no active account owns")
                .register(meterRegistry);
    }

    @OrganizationJob
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    public void measure() {
        try {
            ownerless.set((double) workspaces.countWithoutActiveOwner());
        } catch (RuntimeException e) {
            // Keep the last value: a database blip must not read as "every workspace has an owner".
            log.warn(
                    "Ownerless workspace measurement failed, keeping last value: errorType={}",
                    e.getClass().getName());
        }
    }
}
