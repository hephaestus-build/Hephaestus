package de.tum.cit.aet.hephaestus.context.connections.connection.audit;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ages out who changed a connection and why: a connection audit row keeps its admin and free text no longer than the
 * configuration audit keeps its rows. The row itself stays until workspace purge.
 */
@ConditionalOnServerRole
@Component
@RequiredArgsConstructor
class ConnectionAuditRetentionJob {

    /** The window of the configuration audit and the authentication events. */
    static final int RETENTION_DAYS = 365;

    private static final Logger log = LoggerFactory.getLogger(ConnectionAuditRetentionJob.class);

    private final ConnectionAuditRepository audits;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 25 0 * * *")
    @SchedulerLock(name = "connection-audit-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("Retention ages out rows across every workspace; there is no single tenant to scope it to")
    @Transactional
    public void sweep() {
        int scrubbed = audits.scrubOlderThan(RETENTION_DAYS);
        if (scrubbed > 0)
            log.info(
                    "connection.audit: retention removed the actor of {} rows older than {} days",
                    scrubbed,
                    RETENTION_DAYS);
    }
}
