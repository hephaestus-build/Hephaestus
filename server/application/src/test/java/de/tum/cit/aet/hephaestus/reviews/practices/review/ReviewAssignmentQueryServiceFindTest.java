package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackModeQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The version that one pair of a review pins: a file within the scanned commit, or the item at its own version. */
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
    private final PracticeVersionRepository versions = mock(PracticeVersionRepository.class);
    private final ProductItemQuery itemQuery = mock(ProductItemQuery.class);
    private final ReviewAssignmentQueryService service = new ReviewAssignmentQueryService(
            reviews,
            assignments,
            items,
            versions,
            itemQuery,
            json,
            mock(FeedbackModeQuery.class),
            mock(AccountMembershipQuery.class),
            mock(ResultSourceAuthorization.class));

    @ParameterizedTest(name = "{0} review, {1} pair")
    @CsvSource({
        // A file of a scan is versioned within the scanned commit.
        "SCAN, MEMBER, scm.file, file-version, , file-version, scanned-commit",
        // The repository's own pair of a scan is the repository at the commit, on no other version.
        "SCAN, ITEM, scm.repository, scanned-commit, , scanned-commit, ",
        // An item review's pair keeps the review's base.
        "ITEM, ITEM, scm.pull_request, head-version, base-version, head-version, base-version",
    })
    void shouldPinThePairWithinTheScannedCommitOnlyWhenItIsAFileOfTheScan(
            ReviewKind kind,
            PracticeLevel level,
            String itemKind,
            String pairVersion,
            @Nullable String reviewBase,
            String expectedValue,
            @Nullable String expectedBase) {
        when(reviews.findByIdAndWorkspaceId(REVIEW, WORKSPACE))
                .thenReturn(Optional.of(Review.builder()
                        .id(REVIEW)
                        .workspaceId(WORKSPACE)
                        .itemId(ITEM)
                        .kind(kind)
                        .itemVersion(kind == ReviewKind.SCAN ? "scanned-commit" : "head-version")
                        .baseVersion(reviewBase)
                        .build()));
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeId(WORKSPACE, REVIEW, PRACTICE))
                .thenReturn(Optional.of(ReviewPractice.builder()
                        .reviewId(REVIEW)
                        .workspaceId(WORKSPACE)
                        .practiceId(PRACTICE)
                        .practiceVersionId(VERSION)
                        .level(level)
                        .method(new ReviewMethod(1, "b".repeat(64), List.of()))
                        .build()));
        var detail = json.createObjectNode();
        detail.putNull("developerId");
        when(items.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(WORKSPACE, REVIEW, PRACTICE, ITEM))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .workspaceId(WORKSPACE)
                        .reviewId(REVIEW)
                        .practiceId(PRACTICE)
                        .itemId(ITEM)
                        .itemVersion(pairVersion)
                        .detail(detail)
                        .build()));
        var definition = (ObjectNode) json.valueToTree(
                RuntimeReviewTestData.assignment(null, null).practice().definition());
        definition.putNull("about");
        var version = TestEntities.practiceVersion(VERSION, 1, definition, "v6:" + "c".repeat(64));
        ReflectionTestUtils.setField(version.getPractice(), "id", PRACTICE);
        ReflectionTestUtils.setField(version.getPractice(), "slug", "merge-rule");
        when(versions.findByIdAndWorkspaceId(VERSION, WORKSPACE)).thenReturn(Optional.of(version));
        when(itemQuery.find(WORKSPACE, ITEM))
                .thenReturn(Optional.of(new ItemRef(WORKSPACE, ITEM, new ItemKind(itemKind), 70L, null, null)));

        var found = service.find(WORKSPACE, new ReviewAssignmentId(REVIEW, PRACTICE, ITEM));

        assertThat(found).hasValueSatisfying(assignment -> {
            assertThat(assignment.version()).isEqualTo(new ItemVersion(expectedValue, expectedBase));
            assertThat(assignment.practice().level()).isEqualTo(level);
        });
    }
}
