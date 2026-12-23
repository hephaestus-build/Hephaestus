package de.tum.cit.aet.hephaestus.mentor.adapter;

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
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The model route of a sealed review's mentor work: the workspace's practice review model, as it routes for the scope
 * now. Mentor work for one person takes the route of a review job about them, so their feedback uses the model that
 * reviewed their work. A team's review routes only to the course-approved model, the workspace's team model ({@link
 * RunModelRoutes#isTeamModel}). A work place's review uses the workspace's practice review model without a member. The
 * team AI rule can refuse all three routes before the mentor makes a call.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorReviewRoutes implements ReviewRouteAdmission {
    private final RunModelRoutes routes;
    private final RunModelAdmission models;
    private final TeamAiReviewCheck teamAi;

    @Override
    @Transactional(readOnly = true)
    public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review) {
        if (!teamAi.permits(review.workspaceId(), review.reviewId()))
            return new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED");
        return frozen(scope, review.workspaceId())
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
                ? available(scope, workspace)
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
        return frozen(team, team.workspaceId()).filter(frozen::equals).isPresent();
    }

    /** The scope's route as an attempt freezes it, or empty when its model is not available. */
    private Optional<FrozenRoute> frozen(ReviewScope scope, long workspace) {
        return available(scope, workspace).flatMap(found -> frozen(workspace, found.target()));
    }

    private Optional<ModelRoute> available(ReviewScope scope, long workspace) {
        return route(scope, workspace)
                .filter(found -> models.pinIfAvailable(found).isPresent());
    }

    private Optional<ModelRoute> route(ReviewScope scope, long workspace) {
        return switch (scope) {
            case ReviewScope.Personal(long account) ->
                routes.routeForPeople(workspace, RunModelUse.PRACTICE_REVIEW, List.of(account));
            case ReviewScope.Team(long teamWorkspace, var ignored) ->
                teamWorkspace != workspace
                        ? Optional.empty()
                        : routes.route(workspace, RunModelUse.PRACTICE_REVIEW, null)
                                .filter(found -> routes.isTeamModel(workspace, found.target()));
            // A work place has no member whose AI choice could narrow the route: it takes the workspace's own model.
            case ReviewScope.WorkPlace(long placeWorkspace, var ignored) ->
                placeWorkspace != workspace
                        ? Optional.empty()
                        : routes.route(workspace, RunModelUse.PRACTICE_REVIEW, null);
        };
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
