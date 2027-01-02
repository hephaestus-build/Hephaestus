package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJobMetrics.Job;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJobMetrics.Outcome;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs partition creation and retention of {@code auth_event} according to {@code partman.part_config}.
 *
 * <p>Through {@code maintain_auth_event_partitions()}, which runs as the schema owner: the application's database
 * role owns no table, and partition maintenance creates and drops tables. The function raises an error when pg_partman
 * skipped the table.
 */
@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("auth_event is account/system-scoped; partition maintenance is global, not tenant data")
public class AuthEventPartitionMaintenance {

    private static final Logger log = LoggerFactory.getLogger(AuthEventPartitionMaintenance.class);

    private final AuthEventRepository repository;
    private final PrivacyJobMetrics metrics;

    public AuthEventPartitionMaintenance(AuthEventRepository repository, PrivacyJobMetrics metrics) {
        this.repository = repository;
        this.metrics = metrics;
    }

    @InstallationJob("The partitions hold the audit events of the installation.")
    @Scheduled(cron = "0 10 0 * * *")
    @SchedulerLock(name = "auth-event-partition-maintenance", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void maintain() {
        try {
            repository.maintainPartitions();
        } catch (RuntimeException e) {
            metrics.record(Job.AUTH_EVENT_RETENTION, Outcome.FAILURE);
            log.error("auth.audit: partition maintenance of auth_event failed; the PostgreSQL log names the cause");
            throw e;
        }
        metrics.record(Job.AUTH_EVENT_RETENTION, Outcome.SUCCESS);
        log.debug("auth.audit: pg_partman maintenance executed for auth_event");
    }
}
