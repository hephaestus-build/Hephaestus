package de.tum.cit.aet.hephaestus.mentor.agent.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;

/** The Mentor's real answers to the model proxy for its attempts, over a proxy test's own mocks. */
public final class MentorCallFixtures {
    public static final int WORK_MARGIN = MentorAttemptCalls.WORK_MARGIN;
    public static final int CALLS_PER_EPOCH = MentorAttemptCalls.CALLS_PER_EPOCH;
    public static final int TEAM_CALLS_PER_EPOCH = MentorAttemptCalls.TEAM_CALLS_PER_EPOCH;

    private MentorCallFixtures() {}

    public static CallOwner calls(
            MentorCallSources sources,
            MentorDispatchFence fence,
            RunModelRoutes routes,
            RunModelAdmission models,
            TeamAiReviewCheck teamAi,
            ReviewSnapshotQuery reviews,
            RunModelUsage usage) {
        return new MentorAttemptCalls(
                sources, fence, new MentorReviewRoutes(routes, models, teamAi), routes, teamAi, reviews, usage);
    }
}
