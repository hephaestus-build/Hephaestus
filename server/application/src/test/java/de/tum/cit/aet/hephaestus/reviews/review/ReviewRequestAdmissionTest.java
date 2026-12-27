package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

class ReviewRequestAdmissionTest extends BaseUnitTest {
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewRequestPolicy policy = mock(ReviewRequestPolicy.class);
    private final ReviewBudget budget = mock(ReviewBudget.class);
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final ReviewModelBindings bindings = mock(ReviewModelBindings.class);
    private final WorkspaceQueries workspaces = mock(WorkspaceQueries.class);
    private final ReviewRequestAdmission admission = new ReviewRequestAdmission(
            reviews,
            policy,
            new ReviewGate(
                    mock(ReviewPracticeQueries.class),
                    mock(ItemDescriptorRegistry.class),
                    new JsonMapper(),
                    mock(ClasspathSourceCatalogRegistry.class)),
            new PracticeTrialProperties(Duration.ofDays(30), 1),
            budget,
            items,
            bindings,
            workspaces);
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
    @EnumSource(ReviewOrigin.class)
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
    void shouldReplayWhenTheSameTrialFillsTheLastSlotAfterTheKeyLookup() {
        var key = UUID.randomUUID();
        var id = UUID.randomUUID();
        var request = ReviewRequest.builder()
                .workspaceId(1)
                .itemId(3)
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(7L)
                .practiceIds(List.of(4L))
                .requestKey(key)
                .requestDigest("digest")
                .build();
        when(reviews.findByWorkspaceIdAndRequestKey(1, key))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(
                        Review.builder().id(id).requestDigest("digest").build()));
        when(reviews.countByWorkspaceIdAndKindAndStatusIn(
                        1, ReviewKind.TRIAL, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING)))
                .thenReturn(1L);

        assertThat(admission.admit(request, WorkspacePortFixtures.reviewWorkspace(workspace)))
                .isEqualTo(new ReviewRequestAdmission.Admission.Replay(id));
        verifyNoInteractions(budget, items);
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
                .kind(origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM)
                .origin(origin)
                .requestedById(7L)
                .practiceIds(List.of())
                .build();
    }
}
