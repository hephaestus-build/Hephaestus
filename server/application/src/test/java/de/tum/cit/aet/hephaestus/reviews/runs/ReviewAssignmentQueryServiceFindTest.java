package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.triggers.handler.RuntimeReviewTestData;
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
import tools.jackson.databind.node.ObjectNode;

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
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final ProductItemQuery itemQuery = mock(ProductItemQuery.class);
    private final ReviewAssignmentQueryService service = new ReviewAssignmentQueryService(
            reviews,
            assignments,
            items,
            practices,
            itemQuery,
            json,
            mock(FeedbackModeQuery.class),
            mock(AccountMembershipQuery.class),
            mock(CheckSourceAuthorization.class));

    @ParameterizedTest
    @CsvSource({"ITEM, 7, true, true", "TRIAL, 7, true, true", "ITEM, 8, true, false", "ITEM, 7, false, false"})
    void shouldUseTheBaseOfTheSameItemOnlyWhenTheVersionIsReadable(
            ReviewKind kind, long reviewedItem, boolean readable, boolean expected) {
        when(reviews.findByIdAndWorkspaceId(REVIEW, WORKSPACE))
                .thenReturn(Optional.of(Review.builder()
                        .id(REVIEW)
                        .workspaceId(WORKSPACE)
                        .itemId(reviewedItem)
                        .kind(kind)
                        .itemVersion("head-version")
                        .baseVersion("base-version")
                        .build()));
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
        var definition = (ObjectNode) json.valueToTree(
                RuntimeReviewTestData.assignment(null, null).practice().definition());
        definition.putNull("about");
        if (!readable) definition.put("retiredField", true);
        var version = new PracticeVersionFacts(
                WORKSPACE, VERSION, PRACTICE, "merge-rule", 1, null, "v6:" + "c".repeat(64), VERSION, definition);
        when(practices.versions(WORKSPACE, Set.of(VERSION))).thenReturn(Map.of(VERSION, version));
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
