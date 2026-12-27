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
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A team review takes the workspace's practice review route only while the team AI rule permits it and the
 * route names the course-approved team model ({@link RunModelRoutes#isTeamModel}).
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

    private Optional<ModelRoute> available(ReviewScope scope, SealedReviewRef review) {
        return scope instanceof ReviewScope.Team team ? teamRoute(team, review.workspaceId()) : Optional.empty();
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
