package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.time.ControlledClock;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Instant;
import java.util.function.IntSupplier;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes pairing requests past their end (ADR 0166). Anyone may create a pairing request, so the table must not keep
 * what nobody redeems. Each batch commits on its own; one run deletes at most {@link #MAX_BATCHES} batches, and the next
 * run takes the rest. The sessions that redemption opens are the client-session cleanup's.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The expiry sweep deletes ended pairing requests of every account")
class HostPairingSweeper {

    private static final Logger log = LoggerFactory.getLogger(HostPairingSweeper.class);

    static final int BATCH = 500;
    static final int MAX_BATCHES = 100;

    private final HostPairingRepository pairings;
    private final Clock clock;

    HostPairingSweeper(HostPairingRepository pairings, Clock clock) {
        this.pairings = pairings;
        this.clock = ControlledClock.operationalClock(clock);
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(cron = "0 */10 * * * *")
    @SchedulerLock(name = "host-pairing-sweep", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** One run without the scheduler lock, for a test that drives it. */
    void sweepNow() {
        Instant now = clock.instant();
        int requests = drain(() -> pairings.deleteExpired(now, BATCH));
        if (requests > 0) {
            log.info("host.sweep: deleted {} pairing request(s)", requests);
        }
    }

    private static int drain(IntSupplier batch) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int deleted = batch.getAsInt();
            total += deleted;
            if (deleted < BATCH) break;
        }
        return total;
    }
}
