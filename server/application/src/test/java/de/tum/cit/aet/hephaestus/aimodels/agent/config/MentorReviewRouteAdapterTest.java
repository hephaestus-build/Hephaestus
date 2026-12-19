package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The model route of a sealed review's mentor work (RV3 § 3, V19), and the course policy for team work (12-01): a
 * team's review routes only to the course-approved model, and any other model is refused before any call.
 */
@Tag("unit")
class MentorReviewRouteAdapterTest {
    private static final long WORKSPACE = 3L;
    private static final long ACCOUNT = 7L;
    private static final SealedReviewRef REVIEW = new SealedReviewRef(
            WORKSPACE, UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10"), UUID.randomUUID(), "admission");
    private static final ReviewScope.Team TEAM = new ReviewScope.Team(WORKSPACE, UUID.randomUUID());

    private final MemberAiRoutingAdapter routing = mock(MemberAiRoutingAdapter.class);
    private final LlmModelResolver models = mock(LlmModelResolver.class);
    private final TeamAiReviewCheck teamAi = mock(TeamAiReviewCheck.class);
    private final MentorReviewRouteAdapter routes = new MentorReviewRouteAdapter(routing, models, teamAi);
    private final WorkspaceModelAssignment personal = binding(11L, 12L);
    private final WorkspaceModelAssignment workspace = binding(21L, 22L);

    @BeforeEach
    void setUp() {
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(true);
        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.of(personal));
        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, null)).thenReturn(Optional.of(workspace));
    }

    /** A person's review routes to the model that their own review job would use, within their AI choice. */
    @Test
    void shouldAdmitAPersonsReviewOnTheirOwnRoute() {
        assertThat(routes.admitReview(new ReviewScope.Personal(ACCOUNT), REVIEW))
                .isEqualTo(new RouteAdmission.Admitted(
                        FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L)));
    }

    /**
     * A workspace may bind the instance's model, and the workspace still pays: the route freezes the instance's catalog,
     * and only that catalog's model with these ids still routes.
     */
    @Test
    void shouldFreezeTheInstanceCatalogForAnInstanceModelThatTheWorkspacePaysFor() {
        var person = new ReviewScope.Personal(ACCOUNT);
        var instance = binding(UsageFundingSource.INSTANCE, 11L, 12L);
        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.of(instance));

        assertThat(routes.admitReview(person, REVIEW))
                .isEqualTo(
                        new RouteAdmission.Admitted(FrozenRoute.workspace(WORKSPACE, ModelCatalog.INSTANCE, 11L, 12L)));
        assertThat(routes.routes(person, REVIEW, FrozenRoute.workspace(WORKSPACE, ModelCatalog.INSTANCE, 11L, 12L)))
                .isTrue();
        assertThat(routes.routes(person, REVIEW, FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L)))
                .as("the workspace's model with the same ids")
                .isFalse();
    }

    /** A team's review on the course-approved model is admitted on that model. */
    @Test
    void shouldAdmitATeamsReviewOnlyOnTheCourseApprovedModel() {
        when(routing.isTeamModel(WORKSPACE, workspace)).thenReturn(true);

        assertThat(routes.admitReview(TEAM, REVIEW))
                .isEqualTo(new RouteAdmission.Admitted(
                        FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 21L, 22L)));
    }

    /**
     * Course policy: a team's review whose review model is not the course-approved one is refused at admission, so its
     * attempt ends NOT_ADMITTED and no model is called; the gateway's own read of the route refuses it too.
     */
    @Test
    void shouldRefuseATeamsReviewOnAModelTheCourseDidNotApprove() {
        when(routing.isTeamModel(WORKSPACE, workspace)).thenReturn(false);

        assertThat(routes.admitReview(TEAM, REVIEW)).isEqualTo(new RouteAdmission.Refused("NOT_TEAM_MODEL"));
        assertThat(routes.current(TEAM, REVIEW, FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 21L, 22L)))
                .isEmpty();
        assertThat(routes.admitReview(new ReviewScope.Team(WORKSPACE + 1, TEAM.teamId()), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("NOT_TEAM_MODEL"));
    }

    /** A team's call is on the model that its review routes to, in this workspace: no other model, scope or team. */
    @Test
    void shouldRouteATeamsCallOnlyToTheCourseApprovedModel() {
        var approved = new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 22L, 21L, WORKSPACE);
        assertThat(routes.routesTeam(TEAM, approved))
                .as("a model the course did not approve")
                .isFalse();

        when(routing.isTeamModel(WORKSPACE, workspace)).thenReturn(true);

        assertThat(routes.routesTeam(TEAM, approved)).isTrue();
        assertThat(routes.routesTeam(
                        TEAM, new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 22L, 99L, WORKSPACE)))
                .as("another model")
                .isFalse();
        assertThat(routes.routesTeam(
                        TEAM, new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 22L, 21L, WORKSPACE)))
                .as("the same ids in the other catalogue")
                .isFalse();
    }

    /** Team work that no team AI rule permits is refused for every scope before any route is read. */
    @Test
    void shouldRefuseTeamWorkThatNoTeamAiRulePermitsBeforeItReadsARoute() {
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(false);

        assertThat(routes.admitReview(new ReviewScope.Personal(ACCOUNT), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("TEAM_AI_NOT_PERMITTED"));
        assertThat(routes.current(
                        new ReviewScope.Personal(ACCOUNT),
                        REVIEW,
                        FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L)))
                .isEmpty();
        verify(routing, never()).binding(anyLong(), any(), any());
    }

    /** A person with no permitted model, or a model that is gone, has no route. */
    @Test
    void shouldRefuseAPersonWithNoUsableRoute() {
        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.empty());
        assertThat(routes.admitReview(new ReviewScope.Personal(ACCOUNT), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));

        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.of(personal));
        when(models.resolveIfAvailable(personal)).thenReturn(null);
        assertThat(routes.admitReview(new ReviewScope.Personal(ACCOUNT), REVIEW))
                .isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
    }

    /**
     * A call reads the route again and goes ahead only while it still routes to the model the attempt froze, in the same
     * catalog: the instance's and a workspace's catalogs number their models apart.
     */
    @Test
    void shouldReadTheCurrentRouteOnlyWhileItIsStillTheFrozenOne() {
        var person = new ReviewScope.Personal(ACCOUNT);

        assertThat(routes.current(person, REVIEW, FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L)))
                .hasValueSatisfying(found -> assertThat(found.ref().scope()).isEqualTo(UsageFundingSource.WORKSPACE));
        assertThat(routes.current(person, REVIEW, FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 99L)))
                .isEmpty();
        assertThat(routes.current(person, REVIEW, FrozenRoute.workspace(WORKSPACE, ModelCatalog.INSTANCE, 11L, 12L)))
                .as("the instance's model with the same ids")
                .isEmpty();
        assertThat(routes.current(
                        person, REVIEW, FrozenRoute.workspace(WORKSPACE + 1, ModelCatalog.WORKSPACE, 11L, 12L)))
                .isEmpty();
    }

    /**
     * P2-1: the send fence and the commit ask whether the review still routes to the frozen model. A narrowed AI
     * choice that no longer reaches it, a repointed binding, a disabled model, or a team AI rule turned off all answer
     * no, so no call is made.
     */
    @Test
    void shouldStillRouteOnlyWhileEveryRuleStillReachesTheFrozenModel() {
        var person = new ReviewScope.Personal(ACCOUNT);
        var frozen = FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L);
        assertThat(routes.routes(person, REVIEW, frozen)).isTrue();

        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.empty());
        assertThat(routes.routes(person, REVIEW, frozen))
                .as("a narrowed choice that reaches no model")
                .isFalse();

        var moved = binding(31L, 32L);
        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.of(moved));
        assertThat(routes.routes(person, REVIEW, frozen))
                .as("a choice or binding now on another model")
                .isFalse();

        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.of(personal));
        when(models.resolveIfAvailable(personal)).thenReturn(null);
        assertThat(routes.routes(person, REVIEW, frozen))
                .as("a disabled model or connection")
                .isFalse();

        when(models.resolveIfAvailable(personal))
                .thenReturn(new ResolvedLlmModel(
                        "https://models.invalid", "anthropic-messages", "upstream-11", 32_000, 2_048, null, true));
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(false);
        assertThat(routes.routes(person, REVIEW, frozen))
                .as("the team AI rule turned off")
                .isFalse();
    }

    private WorkspaceModelAssignment binding(long model, long connection) {
        return binding(UsageFundingSource.WORKSPACE, model, connection);
    }

    private WorkspaceModelAssignment binding(UsageFundingSource scope, long model, long connection) {
        var binding = mock(WorkspaceModelAssignment.class);
        when(models.connectionRef(binding))
                .thenReturn(new LlmModelResolver.ConnectionRef(
                        scope, connection, model, scope == UsageFundingSource.WORKSPACE ? WORKSPACE : null));
        when(models.resolveIfAvailable(binding))
                .thenReturn(new ResolvedLlmModel(
                        "https://models.invalid",
                        "anthropic-messages",
                        "upstream-" + model,
                        32_000,
                        2_048,
                        null,
                        true));
        return binding;
    }
}
