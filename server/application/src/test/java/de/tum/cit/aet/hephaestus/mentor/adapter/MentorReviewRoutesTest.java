package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModelCheck;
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
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The model route of a sealed review's mentor work (RV3 § 3, V19), and the course policy for team work (12-01): a
 * team's review routes only to the course-approved model, and any other model is refused before any call.
 */
@Tag("unit")
class MentorReviewRoutesTest {
    private static final long WORKSPACE = 3L;
    private static final long ACCOUNT = 7L;
    private static final SealedReviewRef REVIEW = new SealedReviewRef(
            WORKSPACE, UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10"), UUID.randomUUID(), "admission");
    private static final ReviewScope PERSON = new ReviewScope.Personal(ACCOUNT);
    private static final ReviewScope.Team TEAM = new ReviewScope.Team(WORKSPACE, UUID.randomUUID());
    private static final ReviewScope.WorkPlace PLACE = new ReviewScope.WorkPlace(WORKSPACE, 5L);

    private final RunModelRoutes modelRoutes = mock(RunModelRoutes.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final FrozenRunModelCheck frozenModels = mock(FrozenRunModelCheck.class);
    private final TeamAiReviewCheck teamAi = mock(TeamAiReviewCheck.class);
    private final SealedAdmissions reviews = mock(SealedAdmissions.class);
    private final ReviewAssignmentQuery assignments = mock(ReviewAssignmentQuery.class);
    private final JsonNode reviewed = JsonNodeFactory.instance.objectNode().put("model", "reviewed");
    private final MentorReviewRoutes routes =
            new MentorReviewRoutes(modelRoutes, models, frozenModels, teamAi, reviews, assignments);
    private final ModelRoute personal = route(UsageFundingSource.WORKSPACE, 11L, 12L);
    private final ModelRoute workspace = route(UsageFundingSource.WORKSPACE, 21L, 22L);

    @BeforeEach
    void setUp() {
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(true);
        when(reviews.frozenModel(REVIEW.jobId(), WORKSPACE)).thenReturn(Optional.of(reviewed));
        routesPersonTo(personal);
        when(modelRoutes.route(WORKSPACE, RunModelUse.PRACTICE_REVIEW, null)).thenReturn(Optional.of(workspace));
        when(modelRoutes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, Collections.singletonList(null)))
                .thenReturn(Optional.of(workspace));
    }

    /** A person's review routes to the model of the review job itself, by the same rule for their AI choice. */
    @Test
    void shouldAdmitAPersonsReviewOnTheirOwnRoute() {
        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(admitted(ModelCatalog.WORKSPACE, 11L, 12L));
    }

    /** A review that names no linked person takes the workspace's own model, in its own workspace only. */
    @Test
    void shouldAdmitAWorkPlacesReviewOnTheWorkspacesModel() {
        assertThat(routes.admitReview(PLACE, REVIEW)).isEqualTo(admitted(ModelCatalog.WORKSPACE, 21L, 22L));
        assertThat(routes.admitReview(new ReviewScope.WorkPlace(WORKSPACE + 1, 5L), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
    }

    /**
     * A work place writes about people without being one of them. Its route is the one of a review about them, so a rule
     * for their AI choice that stops the review stops the work place too.
     */
    @Test
    void shouldAskForAWorkPlacesReviewWhatAReviewOfItsPeopleAsks() {
        when(assignments.people(WORKSPACE, REVIEW.reviewId())).thenReturn(List.of(ACCOUNT));
        assertThat(routes.admitReview(PLACE, REVIEW)).isEqualTo(admitted(ModelCatalog.WORKSPACE, 11L, 12L));

        routesPersonTo(null);

        assertThat(routes.admitReview(PLACE, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
        assertThat(routes.routes(PLACE, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 12L)))
                .isFalse();
    }

    /**
     * A workspace may bind the instance's model, and the workspace still pays: the route freezes the instance's catalog,
     * and only that catalog's model with these ids still routes.
     */
    @Test
    void shouldFreezeTheInstanceCatalogForAnInstanceModelThatTheWorkspacePaysFor() {
        routesPersonTo(route(UsageFundingSource.INSTANCE, 11L, 12L));

        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(admitted(ModelCatalog.INSTANCE, 11L, 12L));
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.INSTANCE, 11L, 12L)))
                .isTrue();
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 12L)))
                .as("the workspace's model with the same ids")
                .isFalse();
    }

    /**
     * ADR 0160, amendment of 2026-12-23: the assignment changed after the review, for example because In-house went
     * offline and Cloud is ready. The person's earlier feedback goes to no model but the one that reviewed their work.
     */
    @Test
    void shouldRefuseTheModelThatReplacedTheOneOfTheReview() {
        when(frozenModels.stillResolvesTo(personal, reviewed)).thenReturn(false);
        when(frozenModels.stillResolvesTo(workspace, reviewed)).thenReturn(false);

        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
        assertThat(routes.admitReview(PLACE, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 12L)))
                .isFalse();
    }

    /** A team's review on the course-approved model is admitted on that model. */
    @Test
    void shouldAdmitATeamsReviewOnlyOnTheCourseApprovedModel() {
        when(modelRoutes.isTeamModel(WORKSPACE, workspace.target())).thenReturn(true);

        assertThat(routes.admitReview(TEAM, REVIEW)).isEqualTo(admitted(ModelCatalog.WORKSPACE, 21L, 22L));
    }

    /**
     * Course policy: a team's review whose review model is not the course-approved one is refused at admission, so its
     * attempt ends NOT_ADMITTED and no model is called; a frozen route to that model routes no longer.
     */
    @Test
    void shouldRefuseATeamsReviewOnAModelTheCourseDidNotApprove() {
        when(modelRoutes.isTeamModel(WORKSPACE, workspace.target())).thenReturn(false);

        assertThat(routes.admitReview(TEAM, REVIEW)).isEqualTo(new RouteAdmission.Refused("NOT_TEAM_MODEL"));
        assertThat(routes.routes(TEAM, REVIEW, frozen(ModelCatalog.WORKSPACE, 21L, 22L)))
                .isFalse();
    }

    /** A team's call is on the model that its review routes to, in this workspace: no other model, scope or team. */
    @Test
    void shouldRouteATeamsCallOnlyToTheCourseApprovedModel() {
        var approved = frozen(ModelCatalog.WORKSPACE, 21L, 22L);
        assertThat(routes.routesTeam(TEAM, approved))
                .as("a model the course did not approve")
                .isFalse();

        when(modelRoutes.isTeamModel(WORKSPACE, workspace.target())).thenReturn(true);

        assertThat(routes.routesTeam(TEAM, approved)).isTrue();
        assertThat(routes.routesTeam(TEAM, frozen(ModelCatalog.WORKSPACE, 99L, 22L)))
                .as("another model")
                .isFalse();
        assertThat(routes.routesTeam(TEAM, frozen(ModelCatalog.INSTANCE, 21L, 22L)))
                .as("the same ids in the other catalogue")
                .isFalse();
    }

    /** A team of another workspace has no route, even on a model that this workspace's course approved. */
    @Test
    void shouldRefuseATeamOfAnotherWorkspace() {
        when(modelRoutes.isTeamModel(WORKSPACE, workspace.target())).thenReturn(true);

        assertThat(routes.admitReview(new ReviewScope.Team(WORKSPACE + 1, TEAM.teamId()), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("NOT_TEAM_MODEL"));
    }

    /** Team work that no team AI rule permits is refused for every scope before any route is read. */
    @Test
    void shouldRefuseTeamWorkThatNoTeamAiRulePermitsBeforeItReadsARoute() {
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(false);

        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED"));
        assertThat(routes.admitReview(TEAM, REVIEW)).isEqualTo(new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED"));
        assertThat(routes.admitReview(PLACE, REVIEW)).isEqualTo(new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED"));
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 12L)))
                .isFalse();
        verify(modelRoutes, never()).route(anyLong(), any(), any());
        verify(modelRoutes, never()).routeForPeople(anyLong(), any(), any());
    }

    /** A person with no permitted model, a model that is gone, or a route that names no model, has no route. */
    @Test
    void shouldRefuseAPersonWithNoUsableRoute() {
        routesPersonTo(null);
        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));

        routesPersonTo(personal);
        when(frozenModels.stillResolvesTo(personal, reviewed)).thenReturn(false);
        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));

        var unnamed = new ModelRoute(
                WORKSPACE, 5L, UsageFundingSource.WORKSPACE, DataHandlingTier.IN_HOUSE, ModelTarget.NONE);
        when(frozenModels.stillResolvesTo(unnamed, reviewed)).thenReturn(true);
        routesPersonTo(unnamed);
        assertThat(routes.admitReview(PERSON, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
    }

    /** A call takes the route as it stands now, and none once it is no longer the frozen one. */
    @Test
    void shouldReadTheCurrentRouteOnlyWhileItIsStillTheFrozenOne() {
        var frozen = frozen(ModelCatalog.WORKSPACE, 11L, 12L);
        assertThat(routes.current(PERSON, REVIEW, frozen)).contains(personal);

        assertThat(routes.current(PERSON, REVIEW, frozen(ModelCatalog.INSTANCE, 11L, 12L)))
                .as("the instance's model with the same ids")
                .isEmpty();
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(false);
        assertThat(routes.current(PERSON, REVIEW, frozen))
                .as("the team AI rule turned off")
                .isEmpty();
    }

    /** The review still routes only to the model, connection, catalog and workspace that its attempt froze. */
    @Test
    void shouldStillRouteOnlyToTheFrozenModel() {
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 12L)))
                .isTrue();
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 99L, 12L)))
                .as("another model")
                .isFalse();
        assertThat(routes.routes(PERSON, REVIEW, frozen(ModelCatalog.WORKSPACE, 11L, 99L)))
                .as("another connection")
                .isFalse();
        assertThat(routes.routes(
                        PERSON, REVIEW, FrozenRoute.workspace(WORKSPACE + 1, ModelCatalog.WORKSPACE, 11L, 12L)))
                .as("another workspace")
                .isFalse();
        assertThat(routes.routes(
                        PERSON,
                        REVIEW,
                        new FrozenRoute(
                                FrozenRoute.Payer.PERSONAL_PURSE,
                                null,
                                ModelCatalog.INSTANCE,
                                11L,
                                12L,
                                new FrozenRoute.PersonalTerms(DataHandlingTier.IN_HOUSE, 1L, 32_000, 2_048))))
                .as("a route that the person's own purse pays for")
                .isFalse();
    }

    /**
     * P2-1: the send fence and the commit ask whether the review still routes to the frozen model. A narrowed AI
     * choice that no longer reaches it, a repointed binding, a disabled model, or a team AI rule turned off all answer
     * no, so no call is made.
     */
    @Test
    void shouldStillRouteOnlyWhileEveryRuleStillReachesTheFrozenModel() {
        var frozen = frozen(ModelCatalog.WORKSPACE, 11L, 12L);
        assertThat(routes.routes(PERSON, REVIEW, frozen)).isTrue();

        routesPersonTo(null);
        assertThat(routes.routes(PERSON, REVIEW, frozen))
                .as("a narrowed choice that reaches no model")
                .isFalse();

        routesPersonTo(route(UsageFundingSource.WORKSPACE, 31L, 32L));
        assertThat(routes.routes(PERSON, REVIEW, frozen))
                .as("a choice or binding now on another model")
                .isFalse();

        routesPersonTo(personal);
        when(frozenModels.stillResolvesTo(personal, reviewed)).thenReturn(false);
        assertThat(routes.routes(PERSON, REVIEW, frozen))
                .as("a disabled model or connection")
                .isFalse();

        when(frozenModels.stillResolvesTo(personal, reviewed)).thenReturn(true);
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(false);
        assertThat(routes.routes(PERSON, REVIEW, frozen))
                .as("the team AI rule turned off")
                .isFalse();
    }

    private void routesPersonTo(@Nullable ModelRoute route) {
        when(modelRoutes.routeForPeople(WORKSPACE, RunModelUse.PRACTICE_REVIEW, List.of(ACCOUNT)))
                .thenReturn(Optional.ofNullable(route));
    }

    private ModelRoute route(UsageFundingSource scope, long model, long connection) {
        var route = new ModelRoute(
                WORKSPACE,
                model,
                scope,
                DataHandlingTier.IN_HOUSE,
                new ModelTarget(scope, connection, model, scope == UsageFundingSource.WORKSPACE ? WORKSPACE : null));
        when(models.pinIfAvailable(route)).thenReturn(Optional.of(pin(model)));
        when(frozenModels.stillResolvesTo(route, reviewed)).thenReturn(true);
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
