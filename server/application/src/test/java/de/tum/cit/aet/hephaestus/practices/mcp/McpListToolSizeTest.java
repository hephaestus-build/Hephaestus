package de.tum.cit.aet.hephaestus.practices.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.mcp.McpResultSize;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.practices.model.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A full page of each list tool fits the size budget of {@link McpResultSize}, with the largest rows that the
 * workspace can hold: every catalog practice, and every review reviewing all of them.
 */
@Tag("unit")
class McpListToolSizeTest {
    private static final Instant AT = Instant.parse("2026-11-30T12:00:00.123456Z");

    /** The curated catalog offers 52 practices, so a workspace that adopts all of them reviews 52 per item. */
    private static final int PRACTICES = 52;

    /** GitHub's longest name with owner: an owner of 39 characters and a repository of 100. */
    private static final String LONGEST_REPOSITORY = "o".repeat(39) + "/" + "r".repeat(100);

    private static final String SLUG = "a-practice-slug-of-sixty-characters-which-is-long-for-a-slug";

    @Test
    void shouldFitAPageOfReviewsInTheBudgetWhenEachReviewsEveryCatalogPractice() {
        var reviews = IntStream.range(0, 25)
                .mapToObj(index -> ListReviewsTool.row(summary(practices(PRACTICES))))
                .toList();

        assertThat(McpResultSize.bytes(new ListReviewsTool.Result(reviews, 0, true)))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldCountTheReviewsPracticesByStatusInsteadOfListingThem() {
        var practices = List.of(
                practice(ReviewPracticeStatus.DONE),
                practice(ReviewPracticeStatus.WITHHELD),
                practice(ReviewPracticeStatus.DONE),
                practice(ReviewPracticeStatus.FAILED));

        assertThat(ListReviewsTool.row(summary(practices)).practiceCounts())
                .containsExactly(Map.entry("DONE", 2), Map.entry("WITHHELD", 1), Map.entry("FAILED", 1));
    }

    @Test
    void shouldCountNoPracticesForAReviewWithoutThem() {
        assertThat(ListReviewsTool.row(summary(List.of())).practiceCounts()).isEmpty();
    }

    @Test
    void shouldFitTheWholeCatalogInTheBudget() {
        var practices = IntStream.range(0, PRACTICES)
                .mapToObj(index -> new ListCatalogPracticesTool.Practice(
                        SLUG,
                        "A practice name that is as long as the longest catalog name gets",
                        "ITEM",
                        "a-group-slug-of-some-length",
                        "A group name of some length",
                        "AVAILABLE",
                        "HEPHAESTUS"))
                .toList();

        assertThat(McpResultSize.bytes(new ListCatalogPracticesTool.Result(practices)))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldFitAPageOfPracticesInTheBudget() {
        var page = ListPracticesTool.page(practiceRows(ListPracticesTool.PAGE_SIZE * 3), 0);

        assertThat(page.practices()).hasSize(ListPracticesTool.PAGE_SIZE);
        assertThat(McpResultSize.bytes(page)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldPageThePracticesAndSayWhenNoneAreLeft() {
        var rows = practiceRows(ListPracticesTool.PAGE_SIZE + 3);

        var first = ListPracticesTool.page(rows, 0);
        var last = ListPracticesTool.page(rows, 1);
        var past = ListPracticesTool.page(rows, 7);

        assertThat(first.practices()).hasSize(ListPracticesTool.PAGE_SIZE);
        assertThat(first.hasMore()).isTrue();
        assertThat(last.practices()).hasSize(3);
        assertThat(last.hasMore()).isFalse();
        assertThat(past.practices()).isEmpty();
        assertThat(past.hasMore()).isFalse();
    }

    private static List<ListPracticesTool.Practice> practiceRows(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> new ListPracticesTool.Practice(
                        SLUG + index,
                        "A practice name that is as long as the longest catalog name gets",
                        "ITEM",
                        "a-group-slug-of-some-length",
                        index,
                        12,
                        "1234567",
                        "HEPHAESTUS",
                        new ListPracticesTool.FeedbackMode("SHOW", "SHOW", "WORKSPACE_DEFAULT")))
                .toList();
    }

    private static List<ReviewPracticeDTO> practices(int count) {
        var statuses = ReviewPracticeStatus.values();
        return IntStream.range(0, count)
                .mapToObj(index -> practice(statuses[index % statuses.length]))
                .toList();
    }

    private static ReviewPracticeDTO practice(ReviewPracticeStatus status) {
        return new ReviewPracticeDTO(
                SLUG,
                SLUG,
                PracticeEditedIn.HEPHAESTUS,
                "1",
                1,
                status,
                status == ReviewPracticeStatus.WITHHELD ? "A_REASON_CODE_THAT_IS_RATHER_LONG" : null,
                new ReviewItemCountsDTO(1, 1, 0, 0, 0),
                new ReviewResultCountsDTO(1, 0, 0, 0),
                null,
                PracticeLevel.ITEM);
    }

    private static ReviewSummaryDTO summary(List<ReviewPracticeDTO> practices) {
        return new ReviewSummaryDTO(
                UUID.randomUUID(),
                ReviewContentState.SHOWN,
                ReviewKind.ITEM,
                new ItemRefDTO(
                        "1234567890",
                        "scm.pull_request",
                        "1234567889",
                        IntegrationKind.GITHUB,
                        "#5747",
                        "A title that the list never sends",
                        null,
                        LONGEST_REPOSITORY,
                        null,
                        null),
                null,
                ReviewOrigin.EVENT,
                ReviewStatus.COMPLETE,
                AT,
                AT.plusSeconds(60),
                null,
                null,
                null,
                AT,
                null,
                practices,
                null,
                ReviewFeedbackCountsDTO.from(Map.of()),
                1,
                0,
                null,
                null,
                null,
                ReviewVersionKind.ITEM_REVISION,
                new ReviewAudienceDTO(ReviewAudience.PERSONAL, null),
                null,
                List.of(),
                null);
    }
}
