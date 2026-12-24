package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Whose AI choice decides the model of a review, for its request and for its run. This is the one place of the rule.
 *
 * <p>Most reviews are the workspace's: they run on its model. No AI of a person they are about stops them, In-house
 * allows only an In-house model, and a missing choice limits nothing. A private review is the requester's own: their
 * full choice decides, as in a conversation, although no result names them. So a missing choice also serves no model.
 * Each model must also serve the work of the people that the results name.
 *
 * @param requester the member who asked for a private review, or null for any other review
 * @param people whom the results are about; a null entry is work of nobody in particular
 */
record ReviewModelScope(@Nullable Long requester, List<@Nullable Long> people) {
    ReviewModelScope {
        people = Collections.unmodifiableList(new ArrayList<>(people));
    }

    static ReviewModelScope of(@Nullable Long requester, List<@Nullable Long> people) {
        return new ReviewModelScope(requester, people);
    }

    /** A private review as its request plans it: its results name nobody. */
    static ReviewModelScope ofRequester(long requester) {
        return new ReviewModelScope(requester, Collections.singletonList(null));
    }

    Optional<ModelRoute> route(RunModelRoutes routing, long workspaceId) {
        if (requester == null) return routing.routeForPeople(workspaceId, RunModelUse.PRACTICE_REVIEW, people);
        return routing.route(workspaceId, RunModelUse.PRACTICE_REVIEW, requester)
                .filter(route -> servesPeople(routing, workspaceId, route.target()));
    }

    boolean allows(RunModelRoutes routing, long workspaceId, ModelTarget model) {
        return (requester == null || routing.allows(workspaceId, requester, model))
                && servesPeople(routing, workspaceId, model);
    }

    /** Whether a choice, and not an outage, leaves the review without a model. */
    boolean choiceExcludesEveryReadyModel(RunModelRoutes routing, long workspaceId) {
        if (requester == null)
            return routing.choiceExcludesEveryReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW, people);
        return route(routing, workspaceId).isEmpty() && routing.hasReadyModel(workspaceId, RunModelUse.PRACTICE_REVIEW);
    }

    private boolean servesPeople(RunModelRoutes routing, long workspaceId, ModelTarget model) {
        return people.stream().allMatch(person -> routing.allowsInReview(workspaceId, person, model));
    }
}
