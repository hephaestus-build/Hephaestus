package de.tum.cit.aet.hephaestus.reviews.call;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSavedObservations;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepCalls;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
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

    /** @param leaseRow the lease row as the database holds it: one call at a time, whichever replica asks */
    public static AttemptCallLimits limits(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ReviewSnapshotQuery reviews,
            ScanBudget budget,
            GatewayLimits gatewayLimits,
            RunModelUsage usage,
            AtomicReference<@Nullable UUID> leaseRow) {
        var leases = mock(ScanCallLeases.class);
        lenient().when(leases.take(any(UUID.class), anyLong())).thenAnswer(call -> {
            UUID lease = UUID.randomUUID();
            return leaseRow.compareAndSet(null, lease) ? Optional.of(lease) : Optional.empty();
        });
        doAnswer(call -> {
                    leaseRow.compareAndSet(call.getArgument(2), null);
                    return null;
                })
                .when(leases)
                .release(any(UUID.class), anyLong(), any(UUID.class));
        return new ReviewCallLimits(jobs, runs, reviews, budget, gatewayLimits, usage, leases);
    }
}
