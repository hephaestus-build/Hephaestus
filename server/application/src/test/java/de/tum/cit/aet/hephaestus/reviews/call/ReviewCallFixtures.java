package de.tum.cit.aet.hephaestus.reviews.call;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSavedObservations;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepCalls;
import org.springframework.transaction.PlatformTransactionManager;

/** Reviews' real answers to the model proxy, over a proxy test's own mocks. */
public final class ReviewCallFixtures {
    private ReviewCallFixtures() {}

    /** The reader of a credential's review attempt. */
    public static GatewayAttempts attempts(ReviewJobRepository jobs, AgentRuns runs) {
        return new ReviewAttemptCalls(
                jobs,
                runs,
                mock(ReviewSnapshotQuery.class),
                mock(ReviewPermission.class),
                mock(RunModelRoutes.class),
                mock(ReviewJobLifecycleService.class),
                mock(AttemptCopyReceipts.class),
                mock(ReviewRunKind.class),
                mock(ReviewSavedObservations.class),
                mock(ReviewStepCalls.class),
                transactions());
    }

    public static CallOwner calls(ReviewJobRepository jobs, AgentRuns runs, ReviewSnapshotQuery reviews) {
        return new ReviewAttemptCalls(
                jobs,
                runs,
                reviews,
                mock(ReviewPermission.class),
                mock(RunModelRoutes.class),
                mock(ReviewJobLifecycleService.class),
                mock(AttemptCopyReceipts.class),
                mock(ReviewRunKind.class),
                mock(ReviewSavedObservations.class),
                mock(ReviewStepCalls.class),
                transactions());
    }

    public static CallOwner calls(
            ReviewJobRepository jobs,
            ReviewPermission permission,
            RunModelRoutes routes,
            ReviewJobLifecycleService lifecycle,
            AttemptCopyReceipts receipts,
            ReviewRunKind reviewRuns) {
        return calls(jobs, permission, routes, lifecycle, receipts, reviewRuns, transactions());
    }

    public static AttemptCallScope calls(
            ReviewJobRepository jobs,
            ReviewPermission permission,
            RunModelRoutes routes,
            ReviewJobLifecycleService lifecycle,
            AttemptCopyReceipts receipts,
            ReviewRunKind reviewRuns,
            PlatformTransactionManager transactions) {
        return calls(jobs, mock(AgentRuns.class), permission, routes, lifecycle, receipts, reviewRuns, transactions);
    }

    public static AttemptCallScope calls(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ReviewPermission permission,
            RunModelRoutes routes,
            ReviewJobLifecycleService lifecycle,
            AttemptCopyReceipts receipts,
            ReviewRunKind reviewRuns,
            PlatformTransactionManager transactions) {
        return new ReviewAttemptCalls(
                jobs,
                runs,
                mock(ReviewSnapshotQuery.class),
                permission,
                routes,
                lifecycle,
                receipts,
                reviewRuns,
                mock(ReviewSavedObservations.class),
                mock(ReviewStepCalls.class),
                transactions);
    }

    private static PlatformTransactionManager transactions() {
        return mock(PlatformTransactionManager.class);
    }
}
