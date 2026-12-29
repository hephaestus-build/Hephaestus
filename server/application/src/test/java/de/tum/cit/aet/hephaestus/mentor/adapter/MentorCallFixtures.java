package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Optional;

/** The Mentor's real answers to the model proxy for its attempts, over a proxy test's own mocks. */
public final class MentorCallFixtures {
    public static final int WORK_MARGIN = MentorAttemptCalls.WORK_MARGIN;
    public static final int BOARD_CALLS_PER_EPOCH = MentorAttemptCalls.BOARD_CALLS_PER_EPOCH;

    private MentorCallFixtures() {}

    public static CallOwner calls(
            MentorCallSources sources,
            MentorDispatchFence fence,
            RunModelRoutes routes,
            RunModelAdmission models,
            BoardReviewUse sharedWorkAi,
            ReviewSnapshotQuery reviews,
            RunModelUsage usage) {
        return calls(sources, fence, routes, models, sharedWorkAi, reviews, usage, mock(ResultAdmissionService.class));
    }

    public static CallOwner calls(
            MentorCallSources sources,
            MentorDispatchFence fence,
            RunModelRoutes routes,
            RunModelAdmission models,
            BoardReviewUse sharedWorkAi,
            ReviewSnapshotQuery reviews,
            RunModelUsage usage,
            ResultAdmissionService admissions) {
        return new MentorAttemptCalls(
                sources,
                fence,
                new MentorReviewRoutes(routes, models, sharedWorkAi),
                sharedWorkAi,
                reviews,
                usage,
                admissions);
    }

    public static ReviewRouteAdmission reviewRoutes(
            RunModelRoutes routes, RunModelAdmission models, BoardReviewUse reviewUse) {
        return new MentorReviewRoutes(routes, models, reviewUse);
    }

    /** A sealed review's calls on {@code gateway}; every frozen route still stands. */
    public static ReviewModelCalls reviewCalls(RunModelCalls gateway) {
        var routes = mock(MentorReviewRoutes.class);
        when(routes.current(any(), any(), any())).thenAnswer(call -> {
            FrozenRoute frozen = call.getArgument(2);
            long workspace = call.<SealedReviewRef>getArgument(1).workspaceId();
            var catalog = frozen.catalog() == ModelCatalog.INSTANCE
                    ? UsageFundingSource.INSTANCE
                    : UsageFundingSource.WORKSPACE;
            return Optional.of(new ModelRoute(
                    workspace,
                    1L,
                    UsageFundingSource.WORKSPACE,
                    DataHandlingTier.IN_HOUSE,
                    new ModelTarget(catalog, frozen.connectionId(), frozen.modelId(), workspace)));
        });
        return new MentorReviewCalls(routes, gateway);
    }

    /** A person's own questions on {@code gateway}. */
    public static PersonalModelCalls personalCalls(RunModelCalls gateway) {
        return new MentorPersonalCalls(gateway);
    }
}
