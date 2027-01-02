package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ends each Review that waited or ran when an admin turned Reviews off for the organization. It compares the start of
 * the wait with the time of the last change, so a Review also ends when Reviews are on again before this runs.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class SwitchedOffReviews {
    private static final Logger log = LoggerFactory.getLogger(SwitchedOffReviews.class);

    private final ReviewPermission permission;
    private final Workspaces workspaces;
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ReviewRequestTransactions transactions;
    private final Clock clock;

    @OrganizationJob
    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "switched-off-reviews", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    public void end() {
        // While Reviews are off, one that was admitted at the same moment as the change ends too.
        var at = permission.enabled() ? permission.lastOff().orElse(null) : clock.instant();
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
        var ids = transactions.readOfWorkspace(workspace, () -> reviews.unfinishedSince(workspace, at));
        for (var id : ids) {
            try {
                transactions.writeOfWorkspace(
                        workspace, () -> termination.cancel(workspace, id, ReviewStopReason.PRACTICES_DISABLED));
            } catch (RuntimeException failure) {
                log.warn(
                        "The switch has not ended review {} yet ({})",
                        id,
                        failure.getClass().getSimpleName());
            }
        }
    }
}
