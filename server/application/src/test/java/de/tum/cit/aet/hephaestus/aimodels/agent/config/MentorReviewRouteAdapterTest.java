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

    /** A team's review on a model that the course did not approve has no route, so its call reads none. */
    @Test
    void shouldReadNoRouteForATeamsReviewOnAModelTheCourseDidNotApprove() {
        var frozen = FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 21L, 22L);
        assertThat(routes.current(TEAM, REVIEW, frozen)).isEmpty();

        when(routing.isTeamModel(WORKSPACE, workspace)).thenReturn(true);

        assertThat(routes.current(TEAM, REVIEW, frozen)).isPresent();
    }

    /** Team work that no team AI rule permits has no route for any scope, and no route is read. */
    @Test
    void shouldReadNoRouteForTeamWorkThatNoTeamAiRulePermits() {
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(false);

        assertThat(routes.current(
                        new ReviewScope.Personal(ACCOUNT),
                        REVIEW,
                        FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L)))
                .isEmpty();
        verify(routing, never()).binding(anyLong(), any(), any());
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

    /** A call reads no route once a rule no longer reaches the frozen model. */
    @Test
    void shouldReadNoRouteOnceARuleNoLongerReachesTheFrozenModel() {
        var person = new ReviewScope.Personal(ACCOUNT);
        var frozen = FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L);

        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.empty());
        assertThat(routes.current(person, REVIEW, frozen))
                .as("a narrowed choice that reaches no model")
                .isEmpty();

        when(routing.binding(WORKSPACE, ModelPurpose.PRACTICE_REVIEW, ACCOUNT)).thenReturn(Optional.of(personal));
        when(models.resolveIfAvailable(personal)).thenReturn(null);
        assertThat(routes.current(person, REVIEW, frozen))
                .as("a disabled model or connection")
                .isEmpty();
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
