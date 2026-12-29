package de.tum.cit.aet.hephaestus.work.itemevent;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Work retains evidence and retries a version only until the event deadline. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemEventMaintenance {
    private final ItemEventService events;
    private final ItemEventTiming properties;
    private final Clock clock;
    private final Environment environment;

    @Scheduled(fixedDelay = 15, initialDelay = 5, timeUnit = TimeUnit.MINUTES)
    @SchedulerLock(name = "pending-item-event-reaper", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Work retires old facts across workspaces and requests each version with its workspace.")
    @Transactional
    public void sweep() {
        Instant now = clock.instant();
        events.retire(now);
        if (environment.getProperty(RuntimeRole.AGENT_ENABLED_PROPERTY, Boolean.class, false))
            events.requestPins(now, properties.sweepBatchSize());
    }
}
