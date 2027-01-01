package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import java.time.Clock;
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
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ReviewRequestTransactions transactions;
    private final Clock clock;

    @OrganizationJob
    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "switched-off-reviews", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Finds the reviews that the switch of an organization ends; each ends in its own workspace")
    public void end() {
        // While Reviews are off, one that was admitted at the same moment as the change ends too.
        var at = permission.enabled() ? permission.lastOff().orElse(null) : clock.instant();
        if (at == null) return;
        for (var review : reviews.unfinishedSince(at)) {
            try {
                transactions.writeOfWorkspace(
                        review.getWorkspaceId(),
                        () -> termination.cancel(
                                review.getWorkspaceId(), review.getId(), ReviewStopReason.PRACTICES_DISABLED));
            } catch (RuntimeException failure) {
                log.warn(
                        "The switch has not ended review {} yet ({})",
                        review.getId(),
                        failure.getClass().getSimpleName());
            }
        }
    }
}
