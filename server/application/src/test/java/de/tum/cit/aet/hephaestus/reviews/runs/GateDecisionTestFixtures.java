package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.List;

public final class GateDecisionTestFixtures {

    private GateDecisionTestFixtures() {}

    public static GateDecision.Run automaticRun(Workspace workspace, List<PracticeFacts> practices) {
        return new GateDecision.Run(WorkspacePortFixtures.reviewWorkspace(workspace), practices, ReviewOrigin.EVENT);
    }
}
