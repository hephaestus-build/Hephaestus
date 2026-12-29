package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The model route of a sealed review's mentor work (RV3 § 3, V19), and the workspace's choice of model for shared work: a
 * board's review routes only to the model approved for it, and any other model is refused before any call.
 */
@Tag("unit")
class MentorReviewRoutesTest {
    private static final long WORKSPACE = 3L;
    private static final long ACCOUNT = 7L;
    private static final BoardReviewUse.Allowed ALLOWED = new BoardReviewUse.Allowed(Set.of(DataHandlingTier.IN_HOUSE));
    private static final SealedReviewRef REVIEW = new SealedReviewRef(
            WORKSPACE, UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10"), UUID.randomUUID(), "admission");
    private static final ReviewScope PERSON = new ReviewScope.Personal(ACCOUNT);
    private static final ReviewScope.Board BOARD = new ReviewScope.Board(WORKSPACE, 70L);

    private final RunModelRoutes modelRoutes = mock(RunModelRoutes.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final BoardReviewUse sharedWorkAi = mock(BoardReviewUse.class);
    private final MentorReviewRoutes routes = new MentorReviewRoutes(modelRoutes, models, sharedWorkAi);
    private final ModelRoute workspace = route(UsageFundingSource.WORKSPACE, 21L, 22L);

    @BeforeEach
    void setUp() {
        when(sharedWorkAi.boardUse(WORKSPACE, REVIEW.reviewId(), false)).thenReturn(ALLOWED);
        when(modelRoutes.route(WORKSPACE, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(workspace));
    }

    @Test
    void shouldAdmitABoardsReviewOnlyOnTheApprovedModel() {
        when(modelRoutes.isSharedWorkModel(WORKSPACE, workspace.target())).thenReturn(true);

        assertThat(routes.admitReview(BOARD, REVIEW)).isEqualTo(admitted(ModelCatalog.WORKSPACE, 21L, 22L));
    }

    /**
     * A board's review whose review model is not approved for shared work is refused at admission, so its
     * attempt ends NOT_ADMITTED and no model is called; a frozen route to that model routes no longer.
     */
    @Test
    void shouldRefuseABoardsReviewOnAModelTheWorkspaceDidNotApprove() {
        when(modelRoutes.isSharedWorkModel(WORKSPACE, workspace.target())).thenReturn(false);

        assertThat(routes.admitReview(BOARD, REVIEW)).isEqualTo(new RouteAdmission.Refused("NOT_WORKSPACE_MODEL"));
        assertThat(routes.routes(BOARD, REVIEW, frozen(ModelCatalog.WORKSPACE, 21L, 22L)))
                .isFalse();
    }

    /** A board's call is on the model that its review routes to, in this workspace: no other model, scope or board. */
    @Test
    void shouldRouteABoardsCallOnlyToTheApprovedModel() {
        var approved = frozen(ModelCatalog.WORKSPACE, 21L, 22L);
        assertThat(routes.routesBoard(BOARD, approved, ALLOWED))
                .as("a model the course did not approve")
                .isFalse();

        when(modelRoutes.isSharedWorkModel(WORKSPACE, workspace.target())).thenReturn(true);

        assertThat(routes.routesBoard(BOARD, approved, ALLOWED)).isTrue();
        assertThat(routes.routesBoard(BOARD, frozen(ModelCatalog.WORKSPACE, 99L, 22L), ALLOWED))
                .as("another model")
                .isFalse();
        assertThat(routes.routesBoard(BOARD, frozen(ModelCatalog.INSTANCE, 21L, 22L), ALLOWED))
                .as("the same ids in the other catalogue")
                .isFalse();
    }

    /** A board of another workspace has no route, even on a model that this workspace approved. */
    @Test
    void shouldRefuseABoardOfAnotherWorkspace() {
        when(modelRoutes.isSharedWorkModel(WORKSPACE, workspace.target())).thenReturn(true);

        assertThat(routes.admitReview(new ReviewScope.Board(WORKSPACE + 1, BOARD.boardId()), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("NOT_WORKSPACE_MODEL"));
    }

    /** Shared work that the rule does not permit is refused for every scope before any route is read. */
    @Test
    void shouldRefuseBoardWorkThatNoBoardRulePermitsBeforeItReadsARoute() {
        when(sharedWorkAi.boardUse(WORKSPACE, REVIEW.reviewId(), false))
                .thenReturn(BoardReviewUse.Refused.BOARD_REVIEWS_OFF);

        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(new RouteAdmission.Refused("BOARD_REVIEWS_OFF"));
        assertThat(routes.admitReview(BOARD, REVIEW)).isEqualTo(new RouteAdmission.Refused("BOARD_REVIEWS_OFF"));
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 12L)))
                .isFalse();
        verify(modelRoutes, never()).route(anyLong(), any(), any());
        verify(modelRoutes, never()).routeForPeople(anyLong(), any(), any());
    }

    private ModelRoute route(UsageFundingSource scope, long model, long connection) {
        var route = new ModelRoute(
                WORKSPACE,
                model,
                scope,
                DataHandlingTier.IN_HOUSE,
                new ModelTarget(scope, connection, model, scope == UsageFundingSource.WORKSPACE ? WORKSPACE : null));
        when(models.pinIfAvailable(route)).thenReturn(Optional.of(pin(model)));
        return route;
    }

    private static ModelPin pin(long model) {
        return new ModelPin("anthropic-messages", "upstream-" + model, 32_000, 2_048, null);
    }

    private static FrozenRoute frozen(ModelCatalog catalog, long model, long connection) {
        return FrozenRoute.workspace(WORKSPACE, catalog, model, connection);
    }

    private static RouteAdmission admitted(ModelCatalog catalog, long model, long connection) {
        return new RouteAdmission.Admitted(frozen(catalog, model, connection));
    }
}
