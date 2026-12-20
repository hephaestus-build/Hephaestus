package de.tum.cit.aet.hephaestus.reviews.agent.call;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.agent.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.practices.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/** Reviews' real answers to the model proxy, over a proxy test's own mocks. */
public final class ReviewCallFixtures {
    public static final int WORK_MARGIN = ReviewCallLimits.WORK_MARGIN;

    private ReviewCallFixtures() {}

    /** The reader of a credential's review attempt. */
    public static GatewayAttempts attempts(ReviewJobRepository jobs, AgentRuns runs) {
        return new ReviewAttemptCalls(
                jobs,
                runs,
                mock(ReviewSnapshotQuery.class),
                mock(ReviewMemberAiPolicy.class),
                mock(TeamAiReviewCheck.class),
                mock(ReviewJobLifecycleService.class));
    }

    public static CallOwner calls(ReviewJobRepository jobs, AgentRuns runs, ReviewSnapshotQuery reviews) {
        return new ReviewAttemptCalls(
                jobs,
                runs,
                reviews,
                mock(ReviewMemberAiPolicy.class),
                mock(TeamAiReviewCheck.class),
                mock(ReviewJobLifecycleService.class));
    }

    public static CallOwner calls(
            ReviewJobRepository jobs,
            ReviewMemberAiPolicy members,
            TeamAiReviewCheck teamAi,
            ReviewJobLifecycleService lifecycle) {
        return new ReviewAttemptCalls(
                jobs, mock(AgentRuns.class), mock(ReviewSnapshotQuery.class), members, teamAi, lifecycle);
    }

    /** @param leaseRow the lease row as the database holds it: one call at a time, whichever replica asks */
    public static AttemptCallLimits limits(
            ReviewJobRepository jobs,
            AgentRuns runs,
            ReviewSnapshotQuery reviews,
            ScanBudget budget,
            GatewayLimits gatewayLimits,
            PracticeReviewProperties practiceReview,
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
        return new ReviewCallLimits(jobs, runs, reviews, budget, gatewayLimits, practiceReview, usage, leases);
    }
}
