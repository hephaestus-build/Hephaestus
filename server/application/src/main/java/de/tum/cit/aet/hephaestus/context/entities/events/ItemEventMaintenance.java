package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Work retires unreferenced events and retries pending versions until the event deadline. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemEventMaintenance {
    private final ItemEventService events;
    private final ItemEventRetention retention;
    private final ItemEventTiming properties;
    private final Clock clock;
    private final Environment environment;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelay = 15, initialDelay = 5, timeUnit = TimeUnit.MINUTES)
    @SchedulerLock(name = "pending-item-event-reaper", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Work retires old facts across workspaces and requests each version with its workspace.")
    public void sweep() {
        Instant now = clock.instant();
        retention.retire(now);
        if (RuntimeRole.hasAgentRuntime(environment)) events.requestPins(now, properties.sweepBatchSize());
    }
}
