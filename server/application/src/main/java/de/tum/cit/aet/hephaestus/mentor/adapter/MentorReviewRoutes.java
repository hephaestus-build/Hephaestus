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
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A board review takes the workspace's practice review route only while the board AI rule permits it and the
 * route names the course-approved board model ({@link RunModelRoutes#isSharedWorkModel}).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorReviewRoutes implements ReviewRouteAdmission {
    private final RunModelRoutes routes;
    private final RunModelAdmission models;
    private final BoardReviewUse reviewUse;

    @Override
    @Transactional(readOnly = true)
    public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review) {
        return switch (reviewUse.boardUse(review.workspaceId(), review.reviewId(), false)) {
            case BoardReviewUse.Refused refused -> new RouteAdmission.Refused(refused.name());
            case BoardReviewUse.Allowed allowed ->
                available(scope, review, allowed)
                        .flatMap(found -> frozen(review.workspaceId(), found.target()))
                        .<RouteAdmission>map(RouteAdmission.Admitted::new)
                        .orElseGet(() -> new RouteAdmission.Refused(
                                scope instanceof ReviewScope.Board ? "NOT_WORKSPACE_MODEL" : "NO_ROUTE"));
        };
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
        return reviewUse.boardUse(workspace, review.reviewId(), false) instanceof BoardReviewUse.Allowed allowed
                ? available(scope, review, allowed)
                        .filter(found -> frozen(workspace, found.target())
                                .filter(frozen::equals)
                                .isPresent())
                : Optional.empty();
    }

    /**
     * Whether the board's frozen route still uses an approved model of a tier that the requester permits.
     */
    @Transactional(readOnly = true)
    public boolean routesBoard(ReviewScope.Board board, FrozenRoute frozen, BoardReviewUse.Allowed allowed) {
        return boardRoute(board, board.workspaceId(), allowed)
                .flatMap(found -> frozen(board.workspaceId(), found.target()))
                .filter(frozen::equals)
                .isPresent();
    }

    private Optional<ModelRoute> available(ReviewScope scope, SealedReviewRef review, BoardReviewUse.Allowed allowed) {
        return scope instanceof ReviewScope.Board board
                ? boardRoute(board, review.workspaceId(), allowed)
                : Optional.empty();
    }

    private Optional<ModelRoute> boardRoute(ReviewScope.Board board, long workspace, BoardReviewUse.Allowed allowed) {
        if (board.workspaceId() != workspace) return Optional.empty();
        return routes.route(workspace, RunModelUse.PRACTICE_REVIEW, null)
                .filter(found -> allowed.models().contains(found.tier()))
                .filter(found -> routes.isSharedWorkModel(workspace, found.target()))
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
