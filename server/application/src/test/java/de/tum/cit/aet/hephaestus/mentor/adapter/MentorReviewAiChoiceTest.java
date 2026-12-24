package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelPortFixtures;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.node.NullNode;

/**
 * The mentor's text about a review of a person's work asks the real routing rule for their AI choice. The only review
 * model of the team workspace is a Cloud model, and it reviewed the work.
 */
@Tag("unit")
class MentorReviewAiChoiceTest {
    private static final long WORKSPACE = 3L;
    private static final long ACCOUNT = 7L;
    private static final SealedReviewRef REVIEW =
            new SealedReviewRef(WORKSPACE, UUID.randomUUID(), UUID.randomUUID(), "admission");

    private final MemberAiPreferences preferences = mock(MemberAiPreferences.class);
    private MentorReviewRoutes routes;

    static Stream<ReviewScope> scopes() {
        return Stream.of(new ReviewScope.Personal(ACCOUNT), new ReviewScope.WorkPlace(WORKSPACE, 5L));
    }

    @BeforeEach
    void setUp() {
        var workspace = new Workspace();
        ReflectionTestUtils.setField(workspace, "kind", WorkspaceKind.TEAM);
        var workspaces = mock(WorkspaceRepository.class);
        when(workspaces.findById(WORKSPACE)).thenReturn(Optional.of(workspace));

        var cloud = new WorkspaceModelAssignment();
        cloud.setId(1L);
        cloud.setWorkspaceId(WORKSPACE);
        cloud.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        cloud.setDataHandlingTier(DataHandlingTier.CLOUD);
        cloud.setEnabled(true);
        var target = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 8L, 9L, WORKSPACE);
        var models = mock(LlmModelResolver.class);
        when(models.isAvailable(cloud)).thenReturn(true);
        when(models.connectionRef(cloud)).thenReturn(target);
        when(models.dataHandlingTier(target)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        var assignments = mock(WorkspaceModelAssignmentRepository.class);
        when(assignments.findByWorkspaceIdAndPurpose(WORKSPACE, ModelPurpose.PRACTICE_REVIEW))
                .thenReturn(List.of(cloud));

        var teamAi = mock(TeamAiReviewCheck.class);
        when(teamAi.permits(WORKSPACE, REVIEW.reviewId())).thenReturn(true);
        var reviewed = mock(SealedAdmissions.class);
        when(reviewed.frozenModel(any(), anyLong())).thenReturn(Optional.of(NullNode.instance));
        var people = mock(ReviewAssignmentQuery.class);
        when(people.people(WORKSPACE, REVIEW.reviewId())).thenReturn(List.of(ACCOUNT));
        var routing = new MemberAiRoutingAdapter(
                assignments,
                preferences,
                models,
                WorkspacePortFixtures.queries(workspaces),
                mock(PersonProcessingSuppression.class));
        routes = new MentorReviewRoutes(
                RunModelPortFixtures.routes(routing, models),
                mock(RunModelAdmission.class),
                (route, frozen) -> true,
                teamAi,
                reviewed,
                people);
    }

    /** ADR 0178, amendment of 2026-12-24: In-house limits the review and the text about it alike. */
    @ParameterizedTest
    @MethodSource("scopes")
    void shouldGiveAPersonWhoChoseInHouseNoTextFromACloudModel(ReviewScope scope) {
        chose(AiChoice.IN_HOUSE_ONLY);

        assertThat(routes.admitReview(scope, REVIEW)).isEqualTo(new RouteAdmission.Refused("NO_ROUTE"));
    }

    @ParameterizedTest
    @MethodSource("scopes")
    void shouldStopTheTextWhenThePersonChoosesInHouseAfterTheReview(ReviewScope scope) {
        chose(null);
        var admitted = routes.admitReview(scope, REVIEW);
        assertThat(admitted).isInstanceOf(RouteAdmission.Admitted.class);
        var frozen = ((RouteAdmission.Admitted) admitted).route();
        assertThat(routes.routes(scope, REVIEW, frozen)).isTrue();

        chose(AiChoice.IN_HOUSE_ONLY);

        assertThat(routes.routes(scope, REVIEW, frozen)).isFalse();
        assertThat(routes.current(scope, REVIEW, frozen)).isEmpty();
    }

    private void chose(@Nullable AiChoice choice) {
        when(preferences.forDeveloper(ACCOUNT)).thenReturn(new MemberAiPreferences.Decision(choice));
    }
}
