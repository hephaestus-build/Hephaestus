package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance-wide resumable rights-request backlog")
class PersonDataJobRunner {
    private final PersonDataRequestRepository requests;
    private final PersonDataService service;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelay = 5000)
    @SchedulerLock(name = "personDataErasure", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1S")
    public void run() {
        service.expirePreviews();
        for (UUID id : requests.dueForErasure()) service.run(id);
    }
}
