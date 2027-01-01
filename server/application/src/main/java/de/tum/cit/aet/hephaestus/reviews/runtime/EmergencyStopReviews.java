package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ends each review that ran when an admin stopped the instance. It compares the start of the review with the time of
 * the last stop, so a restart or a release in between leaves no such review running. A review that waited in the queue
 * stays there. A restart of the engine is no stop: {@link RunOutcomes} goes on with those runs.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class EmergencyStopReviews {
    private static final Logger log = LoggerFactory.getLogger(EmergencyStopReviews.class);

    private final EmergencyStop stop;
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final ReviewRequestTransactions transactions;

    @OrganizationJob
    @Scheduled(fixedDelay = 2000)
    @SchedulerLock(name = "emergency-stop-reviews", lockAtMostFor = "PT2M", lockAtLeastFor = "PT1S")
    @WorkspaceAgnostic("Finds the reviews that an emergency stop ends; each review ends in its own workspace")
    public void endRunning() {
        var at = stop.lastOn();
        if (at == null) return;
        for (var review : reviews.runningSince(at)) {
            try {
                transactions.writeOfWorkspace(
                        review.getWorkspaceId(),
                        () -> termination.cancel(
                                review.getWorkspaceId(), review.getId(), ReviewStopReason.EMERGENCY_STOP));
            } catch (RuntimeException failure) {
                log.warn(
                        "The emergency stop has not ended review {} yet ({})",
                        review.getId(),
                        failure.getClass().getSimpleName());
            }
        }
    }
}
