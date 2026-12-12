package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.ControlledClock;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.IntSupplier;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes pairing requests past their end, and team grants that ended more than a day ago (ADR 0166). Anyone may
 * create a pairing request, so the table must not keep what nobody redeems. Each batch commits on its own; one run
 * deletes at most {@link #MAX_BATCHES} batches of each, and the next run takes the rest.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The expiry sweep deletes ended pairing requests and grants of every workspace")
class HostPairingSweeper {

    private static final Logger log = LoggerFactory.getLogger(HostPairingSweeper.class);

    static final int BATCH = 500;
    static final int MAX_BATCHES = 100;

    /** How long a grant stays after it expired or was revoked (H1c case G2). */
    static final Duration ENDED_GRANT_KEPT = Duration.ofDays(1);

    private final HostPairingRepository pairings;
    private final HostGrantRepository grants;
    private final Clock clock;

    HostPairingSweeper(HostPairingRepository pairings, HostGrantRepository grants, Clock clock) {
        this.pairings = pairings;
        this.grants = grants;
        this.clock = ControlledClock.operationalClock(clock);
    }

    @Scheduled(cron = "0 */10 * * * *")
    @SchedulerLock(name = "host-pairing-sweep", lockAtMostFor = "PT5M", lockAtLeastFor = "PT30S")
    public void sweep() {
        sweepNow();
    }

    /** One run without the scheduler lock, for a test that drives it. */
    void sweepNow() {
        Instant now = clock.instant();
        int requests = drain(() -> pairings.deleteExpired(now, BATCH));
        int ended = drain(() -> grants.deleteEndedBefore(now.minus(ENDED_GRANT_KEPT), BATCH));
        if (requests + ended > 0) {
            log.info("host.sweep: deleted {} pairing request(s) and {} ended grant(s)", requests, ended);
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
