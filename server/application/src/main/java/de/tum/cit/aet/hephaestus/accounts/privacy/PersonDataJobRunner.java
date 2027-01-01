package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance-wide resumable rights-request backlog")
class PersonDataJobRunner {
    private final JdbcTemplate jdbc;
    private final PersonDataService service;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelay = 5000)
    @SchedulerLock(name = "personDataErasure", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1S")
    public void run() {
        service.expirePreviews();
        for (UUID id : jdbc.query(
                // A waiting request rests until its next check, so ten waits never hold the others back.
                "SELECT id FROM person_data_request WHERE state='ERASING'"
                        + " AND (next_check_at IS NULL OR next_check_at<=clock_timestamp()) ORDER BY created_at LIMIT 10",
                (rs, row) -> rs.getObject(1, UUID.class))) service.run(id);
    }
}
