package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs partition creation and retention of {@code auth_event} according to {@code partman.part_config}.
 *
 * <p>Through {@code maintain_auth_event_partitions()}, which runs as the schema owner: the application's database
 * role owns no table, and partition maintenance creates and drops tables.
 */
@ConditionalOnServerRole
@Component
@WorkspaceAgnostic("auth_event is account/system-scoped; partition maintenance is global, not tenant data")
public class AuthEventPartitionMaintenance {

    private static final Logger log = LoggerFactory.getLogger(AuthEventPartitionMaintenance.class);

    private final JdbcTemplate jdbcTemplate;

    public AuthEventPartitionMaintenance(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Scheduled(cron = "0 10 0 * * *")
    @SchedulerLock(name = "auth-event-partition-maintenance", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void maintain() {
        jdbcTemplate.execute("SELECT maintain_auth_event_partitions()");
        log.debug("auth.audit: pg_partman maintenance executed for auth_event");
    }
}
