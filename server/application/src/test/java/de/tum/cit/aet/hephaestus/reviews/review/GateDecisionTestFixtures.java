package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;

public final class GateDecisionTestFixtures {

    private GateDecisionTestFixtures() {}

    public static GateDecision.Run automaticRun(Workspace workspace, List<PracticeFacts> practices) {
        return new GateDecision.Run(
                WorkspacePortFixtures.reviewWorkspace(workspace),
                practices,
                workspace.getReviewSettings().getRolloutRevision(),
                ReviewOrigin.EVENT);
    }
}
