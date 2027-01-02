package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ends each review that ran when recovery began. It compares the start of the review with the time of
 * the last hold, so a restart or a release in between leaves no such review running. A review that waited in the queue
 * stays there. A restart of the engine is no stop: {@link RunOutcomes} goes on with those runs.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RestoredReviews {
    private static final Logger log = LoggerFactory.getLogger(RestoredReviews.class);

    private final RestoreBarrierHistory stop;
    private final Workspaces workspaces;
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ReviewRequestTransactions transactions;

    @OrganizationJob
    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "restored-reviews", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    public void endRunning() {
        var at = stop.lastHeldSince().orElse(null);
        if (at == null) return;
        for (long workspace : workspaces.idsOfOrganization()) {
            try {
                OrganizationJobs.workspace(workspace).run(() -> endInWorkspace(workspace, at));
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not check reviews in workspace {} ({})",
                        workspace,
                        failure.getClass().getSimpleName());
            }
        }
    }

    private void endInWorkspace(long workspace, Instant at) {
        var ids = transactions.readOfWorkspace(workspace, () -> reviews.runningSince(workspace, at));
        for (var id : ids) {
            try {
                transactions.writeOfWorkspace(
                        workspace, () -> termination.cancel(workspace, id, ReviewStopReason.RESTORE_HOLD));
            } catch (RuntimeException failure) {
                log.warn(
                        "The restore hold has not ended review {} yet ({})",
                        id,
                        failure.getClass().getSimpleName());
            }
        }
    }
}
