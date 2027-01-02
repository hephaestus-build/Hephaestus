package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class ReviewAssignmentQueryServiceFindTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long PRACTICE = 31;
    private static final long VERSION = 32;
    private static final long ITEM = 7;
    private static final UUID REVIEW = UUID.fromString("30000000-0000-4000-8000-000000000001");

    private final JsonMapper json = new JsonMapper();
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewPracticeRepository assignments = mock(ReviewPracticeRepository.class);
    private final ReviewItemRepository items = mock(ReviewItemRepository.class);
    private final LearningEntries practices = mock(LearningEntries.class);
    private final ProductItemQuery itemQuery = mock(ProductItemQuery.class);
    private final TrialGate gate = mock(TrialGate.class);
    private final ReviewAssignmentQueryService service = new ReviewAssignmentQueryService(
            reviews,
            assignments,
            items,
            practices,
            itemQuery,
            gate,
            mock(AccountMembershipQuery.class),
            mock(CheckSourceAuthorization.class));

    @ParameterizedTest
    @CsvSource({"ITEM, 7, true, false", "TRIAL, 7, true, true", "TRIAL, 8, true, false", "TRIAL, 7, false, false"})
    void shouldUseTheBaseOfTheSameItemOnlyWhenTheVersionIsReadable(
            ReviewKind kind, long reviewedItem, boolean readable, boolean expected) {
        when(reviews.findByIdAndWorkspaceId(REVIEW, WORKSPACE))
                .thenReturn(Optional.of(Review.builder()
                        .id(REVIEW)
                        .workspaceId(WORKSPACE)
                        .itemId(reviewedItem)
                        .kind(kind)
                        .checks(json.createObjectNode().put("trialWorkflowVersion", 42))
                        .itemVersion("head-version")
                        .baseVersion("base-version")
                        .build()));
        if (kind == ReviewKind.TRIAL && reviewedItem == ITEM) {
            when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdIn(WORKSPACE, REVIEW, List.of(PRACTICE)))
                    .thenReturn(List.of(ReviewPractice.builder()
                            .reviewId(REVIEW)
                            .workspaceId(WORKSPACE)
                            .practiceId(PRACTICE)
                            .practiceVersionId(VERSION)
                            .method(new ReviewMethod(1, "b".repeat(64), List.of()))
                            .build()));
            var detail = json.createObjectNode();
            when(items.findByWorkspaceIdAndReviewIdAndItemIdAndPracticeIdIn(WORKSPACE, REVIEW, ITEM, List.of(PRACTICE)))
                    .thenReturn(List.of(ReviewItem.builder()
                            .workspaceId(WORKSPACE)
                            .reviewId(REVIEW)
                            .practiceId(PRACTICE)
                            .itemId(ITEM)
                            .itemVersion("head-version")
                            .detail(detail)
                            .build()));
            var version = mock(LearningEntries.Version.class);
            when(version.entryId()).thenReturn(readable ? PRACTICE : 999L);
            when(version.type()).thenReturn(LearningType.PRACTICE);
            if (readable) {
                when(version.id()).thenReturn(VERSION);
                when(version.key()).thenReturn("merge-rule");
                when(version.name()).thenReturn("Merge rule");
                when(gate.select(WORKSPACE, new ItemKind("github.pull_request"), VERSION, 42L, null))
                        .thenReturn(new TrialGate.Selection(
                                new PinnedPractice.Questions(42, null, "Clear?", "", List.of()), false));
            }
            when(practices.versions(WORKSPACE, Set.of(VERSION))).thenReturn(Map.of(VERSION, version));
        }
        when(itemQuery.find(WORKSPACE, ITEM))
                .thenReturn(Optional.of(new ItemRef(WORKSPACE, ITEM, new ItemKind("github.pull_request"), null)));

        var found = service.find(WORKSPACE, new ReviewAssignmentId(REVIEW, PRACTICE, ITEM));

        if (!expected) {
            assertThat(found).isEmpty();
            return;
        }
        assertThat(found).hasValueSatisfying(assignment -> {
            assertThat(assignment.version()).isEqualTo(new ItemVersion("head-version", "base-version"));
        });
    }
}
