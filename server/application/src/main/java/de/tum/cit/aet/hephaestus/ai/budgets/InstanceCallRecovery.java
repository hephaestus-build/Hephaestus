package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.usage.LedgerPlaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Settles a call whose durable deadline passed and that nobody measured, such as one of a replica that stopped. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Recovery settles only calls whose deadline passed; it does not claim workspace work")
class InstanceCallRecovery {
    private static final String INTERVAL = "PT30S";

    private final LlmUsageRecorder recorder;
    private final LedgerPlaces places;

    @OrganizationJob
    @Scheduled(fixedDelayString = INTERVAL, initialDelayString = "PT10S")
    @SchedulerLock(name = "llm-instance-call-recovery", lockAtMostFor = "PT5M", lockAtLeastFor = INTERVAL)
    public void recover() {
        places.visit(recorder::recoverInstanceCalls);
    }
}
