package de.tum.cit.aet.hephaestus.ai.models.run.model;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Which model serves whom: a person's AI choice and the workspace's assignments, decided by AI Models. */
public interface RunModelRoutes {
    /**
     * The route of a run for one developer, or for nobody when {@code developerId} is null. For nobody, it is the ready
     * assignment with the strictest data handling: In-house, then Cloud, then Undeclared.
     */
    Optional<ModelRoute> route(long workspaceId, RunModelUse use, @Nullable Long developerId);

    /**
     * The route of a run whose work concerns all of {@code people}. A null entry is work of nobody in particular. The
     * list is never empty: a review declares its subjects.
     */
    Optional<ModelRoute> routeForPeople(long workspaceId, RunModelUse use, List<@Nullable Long> people);

    /** Whether any assignment of the workspace for this use is ready, whoever it may serve. */
    boolean hasReadyModel(long workspaceId, RunModelUse use);

    /**
     * Whether a person's choice rules out every ready assignment for this use. For a review of a team workspace, a choice that limits
     * its models is also the cause if nothing is ready and no assignment is within the choice.
     */
    boolean choiceExcludesEveryReadyModel(long workspaceId, RunModelUse use, List<@Nullable Long> people);

    /**
     * Whether a call of a conversation for {@code developerId} may go to {@code model}. A null id is work of nobody in
     * particular, which needs a model with a declared data-handling tier.
     */
    boolean allows(long workspaceId, @Nullable Long developerId, ModelTarget model);

    /** Whether a call for {@code developerId} of a review, or of the mentor's work on it, may go to {@code model}. */
    boolean allowsInReview(long workspaceId, @Nullable Long developerId, ModelTarget model);

    /** The kind of {@code model} as it is declared now; empty for a model that the workspace does not hold. */
    Optional<DataHandlingTier> kindOf(long workspaceId, ModelTarget model);

    /** Whether {@code model} is the workspace's model for shared work, such as a board. */
    boolean isSharedWorkModel(long workspaceId, ModelTarget model);
}
