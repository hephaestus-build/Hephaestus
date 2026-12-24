package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModelCheck;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The model route of a sealed review's mentor work: the workspace's practice review model, as it routes for the scope
 * now. Mentor work for one person takes the route of a review job about them. Their feedback and that of a work place
 * use only the model that the review's own job froze: when the assignment changed since, there is no route, as there is
 * none for that job. A team's review routes only to the course-approved model, the workspace's team model ({@link
 * RunModelRoutes#isTeamModel}). A work place has no member of its own, so its review takes the route of the people that
 * the review is about, as the review's job does. The team AI rule can refuse all three routes before the mentor makes a
 * call.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorReviewRoutes implements ReviewRouteAdmission {
    private final RunModelRoutes routes;
    private final RunModelAdmission models;
    private final FrozenRunModelCheck frozenModels;
    private final TeamAiReviewCheck teamAi;
    private final SealedAdmissions reviews;
    private final ReviewAssignmentQuery assignments;

    @Override
    @Transactional(readOnly = true)
    public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review) {
        if (!teamAi.permits(review.workspaceId(), review.reviewId()))
            return new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED");
        return available(scope, review)
                .flatMap(found -> frozen(review.workspaceId(), found.target()))
                .<RouteAdmission>map(RouteAdmission.Admitted::new)
                .orElseGet(() ->
                        new RouteAdmission.Refused(scope instanceof ReviewScope.Team ? "NOT_TEAM_MODEL" : "NO_ROUTE"));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean routes(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
        return now(scope, review, frozen).isPresent();
    }

    /**
     * The route as it stands now, only while it is still {@code frozen}: a route that moved since the attempt froze it is
     * not called.
     */
    @Transactional(readOnly = true)
    public Optional<ModelRoute> current(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
        return now(scope, review, frozen);
    }

    private Optional<ModelRoute> now(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
        long workspace = review.workspaceId();
        return teamAi.permits(workspace, review.reviewId())
                ? available(scope, review)
                        .filter(found -> frozen(workspace, found.target())
                                .filter(frozen::equals)
                                .isPresent())
                : Optional.empty();
    }

    /**
     * Whether a team's review routes to {@code frozen} now. It does not ask the team AI rule: the caller does, which
     * names that refusal.
     */
    @Transactional(readOnly = true)
    public boolean routesTeam(ReviewScope.Team team, FrozenRoute frozen) {
        return teamRoute(team, team.workspaceId())
                .flatMap(found -> frozen(team.workspaceId(), found.target()))
                .filter(frozen::equals)
                .isPresent();
    }

    /** The scope's route for the review, or empty when its model is not available or not the one of the review's job. */
    private Optional<ModelRoute> available(ReviewScope scope, SealedReviewRef review) {
        long workspace = review.workspaceId();
        return switch (scope) {
            case ReviewScope.Team team -> teamRoute(team, workspace);
            case ReviewScope.Personal(long account) -> reviewRoute(review, List.of(account));
            case ReviewScope.WorkPlace(long placeWorkspace, var ignored) ->
                placeWorkspace == workspace
                        ? reviewRoute(review, assignments.people(workspace, review.reviewId()))
                        : Optional.empty();
        };
    }

    /**
     * The route that a review about these people gets now, while it is still the one that the review's own job froze.
     * The review and the mentor's work on it ask the same method, so one rule for the people's AI choice covers both.
     */
    private Optional<ModelRoute> reviewRoute(SealedReviewRef review, List<Long> people) {
        long workspace = review.workspaceId();
        List<@Nullable Long> subjects = new ArrayList<>(people);
        // A review that names no linked person asks for nobody in particular, as its job does.
        if (subjects.isEmpty()) subjects.add(null);
        return routes.routeForPeople(workspace, RunModelUse.PRACTICE_REVIEW, subjects)
                .filter(found -> reviews.frozenModel(review.jobId(), workspace)
                        .filter(frozen -> frozenModels.stillResolvesTo(found, frozen))
                        .isPresent());
    }

    private Optional<ModelRoute> teamRoute(ReviewScope.Team team, long workspace) {
        if (team.workspaceId() != workspace) return Optional.empty();
        return routes.route(workspace, RunModelUse.PRACTICE_REVIEW, null)
                .filter(found -> routes.isTeamModel(workspace, found.target()))
                .filter(found -> models.pinIfAvailable(found).isPresent());
    }

    /** The route of a call to {@code target} that the workspace pays for; empty when the target names no model. */
    static Optional<FrozenRoute> frozen(long workspace, ModelTarget target) {
        var scope = target.scope();
        var model = target.modelId();
        var connection = target.connectionId();
        if (scope == null || model == null || connection == null) return Optional.empty();
        var catalog = switch (scope) {
            case INSTANCE -> ModelCatalog.INSTANCE;
            case WORKSPACE -> ModelCatalog.WORKSPACE;
        };
        return Optional.of(FrozenRoute.workspace(workspace, catalog, model, connection));
    }
}
