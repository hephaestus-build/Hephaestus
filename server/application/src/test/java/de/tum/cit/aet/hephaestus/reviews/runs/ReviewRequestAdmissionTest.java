package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ReviewRequestAdmissionTest extends BaseUnitTest {
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewRequestPolicy policy = mock(ReviewRequestPolicy.class);
    private final ReviewBudget budget = mock(ReviewBudget.class);
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ReviewModelBindings bindings = mock(ReviewModelBindings.class);
    private final WorkspaceQueries workspaces = mock(WorkspaceQueries.class);
    private final ReviewPlanner planner = mock(ReviewPlanner.class);
    private final ReviewRequestAdmission admission = new ReviewRequestAdmission(
            reviews,
            policy,
            new ReviewGate(mock(WorkflowsInUse.class), mock(ItemDescriptorRegistry.class), ReviewSwitchFixtures.on()),
            budget,
            items,
            bindings,
            workspaces,
            planner);
    private final Workspace workspace = new Workspace();

    @BeforeEach
    void setUp() {
        workspace.setId(1L);
        workspace.resume();
        workspace.getFeatures().setPracticesEnabled(true);
        workspace.getFeatures().setPracticeReviewRequestEnabled(true);
        workspace.getFeatures().setPracticeReviewEventEnabled(true);
    }

    /** The pin follows the admission, and the pin of a document or a thread reads the choices of its writers. */
    @ParameterizedTest
    @EnumSource(value = ReviewOrigin.class, mode = EnumSource.Mode.EXCLUDE, names = "TRIAL")
    void shouldRefuseEachReviewOfAnItemForAMissingModelBeforeAnythingElse(ReviewOrigin origin) {
        when(bindings.noModelReady(1)).thenReturn(true);

        assertThatThrownBy(() -> admission.admit(request(origin), WorkspacePortFixtures.reviewWorkspace(workspace)))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
        verifyNoInteractions(policy, budget, items);
    }

    @Test
    void shouldLeaveTheModelAndBudgetDecisionForATrialToItsPinnedVersion() {
        var request = trial(UUID.randomUUID());
        when(budget.canRequest(1)).thenReturn(false);

        assertThat(admission.admit(request, WorkspacePortFixtures.reviewWorkspace(workspace)))
                .isInstanceOfSatisfying(
                        ReviewRequestAdmission.Admission.Admitted.class,
                        admitted -> assertThat(admitted.budgetAvailable()).isFalse());
        verifyNoInteractions(bindings, planner);
    }

    @Test
    void shouldAskForBudgetOnlyIfAModelRuns() {
        var admitted = new ReviewRequestAdmission.Admission.Admitted(
                new ItemRef(1, 3, new ItemKind("github.pull_request"), null), false);

        assertThatCode(() -> admitted.requireBudget(false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> admitted.requireBudget(true)).isInstanceOf(ReviewRequestRejected.class);
    }

    private static ReviewRequest trial(UUID key) {
        return ReviewRequest.builder()
                .workspaceId(1)
                .itemId(3)
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(7L)
                .practiceIds(List.of(4L))
                .requestKey(key)
                .requestDigest("digest")
                .build();
    }

    @Test
    void shouldDeferTheModelDecisionToSelectionWhenAWorkflowNeedsNoModel() {
        workspaceIsStored();
        when(bindings.noModelReady(1)).thenReturn(true);
        when(planner.hasWorkflowWithoutModel(1)).thenReturn(true);
        assertThat(admission.refusalOfTheWorkspace(1)).isEmpty();
    }

    @Test
    void shouldAnswerWithAMissingModelForTheWorkspace() {
        workspaceIsStored();
        when(bindings.noModelReady(1)).thenReturn(true);

        assertThatThrownBy(() -> admission.refusalOfTheWorkspace(1))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
    }

    @Test
    void shouldAnswerWithTheGateBeforeAMissingModel() {
        workspace.getFeatures().setPracticeReviewRequestEnabled(false);
        workspaceIsStored();

        assertThat(admission.refusalOfTheWorkspace(1)).contains(ReviewRequestReason.GATE_WITHHELD);
        verifyNoInteractions(bindings);
    }

    @Test
    void shouldRefuseNothingForAWorkspaceWithAReadyModel() {
        workspaceIsStored();

        assertThat(admission.refusalOfTheWorkspace(1)).isEmpty();
    }

    private void workspaceIsStored() {
        var stored = WorkspacePortFixtures.reviewWorkspace(workspace);
        when(workspaces.findById(1)).thenReturn(Optional.of(stored));
    }

    private static ReviewRequest request(ReviewOrigin origin) {
        return ReviewRequest.builder()
                .workspaceId(1)
                .itemId(3)
                .kind(ReviewKind.ITEM)
                .origin(origin)
                .requestedById(7L)
                .practiceIds(List.of())
                .build();
    }
}
