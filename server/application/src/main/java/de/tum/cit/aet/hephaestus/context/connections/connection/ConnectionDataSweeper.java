package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The second step of an ending: erases the data of each connection whose erasure date has come, also in a paused or
 * closed workspace. A disconnect calls it at once; the pass takes the dates that come later and every erasure that
 * failed. Each owner commits on its own, so a failure keeps the earlier deletions. The pass also erases the data of an
 * integration that is turned off.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The pass erases the due connections of every workspace")
public class ConnectionDataSweeper {

    private static final Logger log = LoggerFactory.getLogger(ConnectionDataSweeper.class);

    private final ConnectionRepository connections;
    private final ConnectionErasures erasures;
    private final CleanupRuns.Cleanup cleanup;
    private final Clock clock;

    ConnectionDataSweeper(
            ConnectionRepository connections, ConnectionErasures erasures, CleanupRuns runs, Clock clock) {
        this.connections = connections;
        this.erasures = erasures;
        this.cleanup = runs.cleanup("connection_erasure");
        this.clock = clock;
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 5/10 * * * *")
    @SchedulerLock(name = "connection-data-erasure", lockAtMostFor = "PT30M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** One pass without the scheduler lock, for a test that drives it. */
    public void sweepNow() {
        int erased = 0;
        boolean complete = false;
        try {
            boolean pending = false;
            for (var due : connections.findDueErasures(clock.instant())) {
                try {
                    switch (erasures.eraseDue(due.workspaceId(), due.connectionId())) {
                        case DONE -> erased++;
                        case MORE -> pending = true;
                        case SKIPPED -> {}
                    }
                } catch (RuntimeException e) {
                    pending = true;
                    logFailure(due.workspaceId(), due.connectionId(), e);
                }
            }
            complete = !pending;
        } finally {
            if (complete) cleanup.ended(erased, true);
            else cleanup.failed(erased);
        }
    }

    /** The first try, right after the disconnect committed. The connection has ended already, so a failure only waits. */
    void eraseNow(long workspaceId, long connectionId) {
        try {
            erasures.eraseDue(workspaceId, connectionId);
        } catch (RuntimeException e) {
            logFailure(workspaceId, connectionId, e);
        }
    }

    private static void logFailure(long workspaceId, long connectionId, RuntimeException e) {
        log.atError()
                .addKeyValue("event.name", "connection.erasure_failed")
                .addKeyValue("connection.id", connectionId)
                .addKeyValue("workspace.id", workspaceId)
                .setCause(e)
                .log("Could not erase the data of an ended connection. The next pass tries again");
    }
}
