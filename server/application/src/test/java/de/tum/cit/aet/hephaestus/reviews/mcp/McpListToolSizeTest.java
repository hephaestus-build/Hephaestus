package de.tum.cit.aet.hephaestus.reviews.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpResultSize;
import de.tum.cit.aet.hephaestus.practices.catalog.mcp.ListCatalogPracticesTool;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.practice.mcp.ListPracticeProposalsTool;
import de.tum.cit.aet.hephaestus.practices.practice.mcp.ListPracticeVersionsTool;
import de.tum.cit.aet.hephaestus.practices.practice.mcp.ListPracticesTool;
import de.tum.cit.aet.hephaestus.practices.practice.mcp.McpVersionStatus;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewAudienceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.DeliveryEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.DispatchHoldEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.FeedbackModeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.QueueBudgetEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.QueueStallEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.ScopeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewHealthDTO.StoppedPracticesEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewResultCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimeSharesDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewTimingStageDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepContents;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewStepsDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.Collections;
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
    void shouldFitAFullQueueHeadInTheBudgetWithLongItemReferences() {
        // A 255-character repository path exercises labels with nested GitLab subgroups.
        String repository = "group/" + "subgroup/".repeat(17) + "r".repeat(96);
        String number = "!" + Integer.MAX_VALUE;
        var item = new ItemRefDTO(
                Long.toString(Long.MAX_VALUE),
                "scm.pull_request",
                null,
                IntegrationKind.GITLAB,
                number,
                "A title that the tool does not send",
                null,
                repository,
                null,
                null);
        var rows = IntStream.range(0, 5)
                .mapToObj(index -> new ReviewQueueItemDTO(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        ReviewJobStatus.QUEUED,
                        true,
                        item,
                        AT,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null))
                .toList();
        var queue = GetReviewQueueTool.Result.of(new ReviewQueueDTO(
                AT,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                AT,
                Long.MAX_VALUE,
                rows,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                1e17,
                null));

        assertThat(queue.head())
                .hasSize(5)
                .allSatisfy(row -> assertThat(row.item().label()).isEqualTo(repository + number));
        assertThat(McpResultSize.bytes(queue)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldFitEveryHealthProblemThatCanHoldTogetherInTheBudget() {
        long count = Long.MAX_VALUE;
        var dispatch = new DispatchHoldEvidenceDTO(count, count, count, count, count);
        // A practice slug is at most 64 characters, and a problem names at most 20 practices.
        var stopped = new StoppedPracticesEvidenceDTO(count, Collections.nCopies(20, "s".repeat(64)));
        var result = new GetReviewHealthTool.Result(List.of(
                new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(count, Double.MAX_VALUE, 0, Double.MAX_VALUE, dispatch),
                        "get_review_queue"),
                new Problem(
                        Code.QUEUE_HELD_FOR_BUDGET,
                        Severity.WARNING,
                        new QueueBudgetEvidenceDTO(count),
                        "get_review_queue"),
                new Problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, stopped, "list_practices"),
                new Problem(Code.NO_MODEL, Severity.CRITICAL, stopped, "list_practices"),
                new Problem(Code.UNOFFERED_CAPABILITIES, Severity.WARNING, stopped, "list_practices"),
                new Problem(Code.UNCAPTURABLE_READS, Severity.WARNING, stopped, "list_practices"),
                new Problem(
                        Code.DELIVERY_PAUSED,
                        Severity.WARNING,
                        new DeliveryEvidenceDTO(PracticeDeliveryStatus.PAUSED),
                        "get_feedback_settings"),
                new Problem(
                        Code.FEEDBACK_OFF,
                        Severity.WARNING,
                        new FeedbackModeEvidenceDTO(count, count),
                        "list_practices"),
                new Problem(
                        Code.NOTHING_IN_SCOPE,
                        Severity.WARNING,
                        new ScopeEvidenceDTO(0, Integer.MAX_VALUE),
                        "get_review_settings")));

        assertThat(McpResultSize.bytes(result)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldFitTimingInTheBudgetWithEveryStageAndSharePresent() {
        var stage = new ReviewTimingStageDTO(Long.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE);
        var shares = new ReviewTimeSharesDTO(1.0 / 6, 1.0 / 6, 1.0 / 6, 1.0 / 6, 1.0 / 6, 1.0 / 6);
        var timing = GetReviewTimingTool.Result.of(new ReviewTimingDTO(
                AT.minusSeconds(90 * 86400L),
                AT,
                stage,
                stage,
                stage,
                stage,
                stage,
                stage,
                shares,
                null,
                stage,
                shares,
                null,
                stage,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                Long.MAX_VALUE));

        assertThat(McpResultSize.bytes(timing)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldCountTheReviewsPracticesByStatusInsteadOfListingThem() {
        var practices = List.of(
                practice(ReviewPracticeStage.DONE),
                practice(ReviewPracticeStage.WITHHELD),
                practice(ReviewPracticeStage.DONE),
                practice(ReviewPracticeStage.FAILED));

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

    @Test
    void shouldFitAPageOfStepsInTheBudgetAndPageThem() {
        // A path has at most 512 characters and a name 64.
        var rows = IntStream.range(0, ListReviewStepsTool.PAGE_SIZE + 3)
                .mapToObj(index -> new ReviewStepDTO(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Integer.MAX_VALUE,
                        "p".repeat(512),
                        "p".repeat(512),
                        "n".repeat(64),
                        "l".repeat(80),
                        ReviewStepKind.WORKFLOW,
                        new ReviewStepPracticeDTO("s".repeat(64), "n".repeat(255)),
                        ReviewStepView.State.INTERRUPTED,
                        ReviewStepReason.SOURCE_UNAVAILABLE,
                        AT,
                        AT,
                        ReviewStepContents.UNAVAILABLE))
                .toList();
        var found = new ReviewStepsDTO(UUID.randomUUID(), ReviewContentState.UNAVAILABLE, rows);

        var first = ListReviewStepsTool.page(found, 0);
        var last = ListReviewStepsTool.page(found, 1);

        assertThat(first.steps()).hasSize(ListReviewStepsTool.PAGE_SIZE).allSatisfy(step -> {
            assertThat(step.practiceSlug()).isEqualTo("s".repeat(64));
            assertThat(step.practiceName()).isEqualTo("n".repeat(255));
        });
        assertThat(first.hasMore()).isTrue();
        assertThat(McpResultSize.bytes(first)).isLessThan(McpResultSize.BUDGET_BYTES);
        assertThat(last.steps()).hasSize(3);
        assertThat(last.hasMore()).isFalse();
        assertThat(ListReviewStepsTool.page(found, Integer.MAX_VALUE).steps()).isEmpty();
    }

    @Test
    void shouldFitAPageOfProposalsInTheBudgetAndPageThem() {
        var rows = IntStream.range(0, ListPracticeProposalsTool.PAGE_SIZE + 3)
                .mapToObj(index -> new ListPracticeProposalsTool.Proposal(
                        SLUG + index,
                        "\"" + "a".repeat(64) + "\"",
                        "A practice name that is as long as the longest catalog name gets",
                        "scm.pull_request_review",
                        "a-group-slug-of-some-length",
                        "ACTIVE",
                        Integer.MAX_VALUE,
                        Long.toString(Long.MAX_VALUE),
                        Long.toString(Long.MAX_VALUE),
                        "NOT_TRIED",
                        UUID.randomUUID().toString()))
                .toList();

        var first = ListPracticeProposalsTool.page(rows, 0);
        var last = ListPracticeProposalsTool.page(rows, 1);

        assertThat(first.proposals()).hasSize(ListPracticeProposalsTool.PAGE_SIZE);
        assertThat(first.hasMore()).isTrue();
        assertThat(McpResultSize.bytes(first)).isLessThan(McpResultSize.BUDGET_BYTES);
        assertThat(last.proposals()).hasSize(3);
        assertThat(last.hasMore()).isFalse();
        assertThat(ListPracticeProposalsTool.page(rows, 7).proposals()).isEmpty();
    }

    @Test
    void shouldFitAPageOfPracticeVersionsInTheBudgetAndPageThem() {
        var status = new McpVersionStatus(
                "PUBLISHED",
                "NOT_TESTED",
                UUID.randomUUID().toString(),
                new McpVersionStatus.Workflow(
                        "PACKAGE", new McpVersionStatus.WorkflowPackage("k".repeat(64), Integer.MAX_VALUE)),
                "Hephaestus cannot check work with this version any more. Save its text as a new version.");
        var rows = IntStream.range(0, ListPracticeVersionsTool.PAGE_SIZE + 3)
                .mapToObj(index -> new ListPracticeVersionsTool.Version(
                        Long.toString(Long.MAX_VALUE),
                        Integer.MAX_VALUE,
                        "A practice name that is as long as the longest catalog name gets",
                        "2026-12-27T13:33:09.123456Z",
                        false,
                        status))
                .toList();

        var first = ListPracticeVersionsTool.page(rows, 0);
        var last = ListPracticeVersionsTool.page(rows, 1);

        assertThat(first.versions()).hasSize(ListPracticeVersionsTool.PAGE_SIZE);
        assertThat(first.hasMore()).isTrue();
        assertThat(McpResultSize.bytes(first)).isLessThan(McpResultSize.BUDGET_BYTES);
        assertThat(last.versions()).hasSize(3);
        assertThat(last.hasMore()).isFalse();
        assertThat(ListPracticeVersionsTool.page(rows, 7).versions()).isEmpty();
    }

    private static List<ListPracticesTool.Practice> practiceRows(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> new ListPracticesTool.Practice(
                        SLUG + index,
                        "A practice name that is as long as the longest catalog name gets",
                        "ITEM",
                        false,
                        "a-group-slug-of-some-length",
                        index,
                        12,
                        "1234567",
                        "HEPHAESTUS",
                        new ListPracticesTool.FeedbackMode("SHOW", "SHOW", "WORKSPACE_DEFAULT", true)))
                .toList();
    }

    private static List<ReviewPracticeDTO> practices(int count) {
        var statuses = ReviewPracticeStage.values();
        return IntStream.range(0, count)
                .mapToObj(index -> practice(statuses[index % statuses.length]))
                .toList();
    }

    private static ReviewPracticeDTO practice(ReviewPracticeStage status) {
        return new ReviewPracticeDTO(
                SLUG,
                SLUG,
                "1",
                1,
                status,
                status == ReviewPracticeStage.WITHHELD ? "A_REASON_CODE_THAT_IS_RATHER_LONG" : null,
                new ReviewItemCountsDTO(1, 1, 0, 0, 0),
                new ReviewResultCountsDTO(1, 0, 0, 0),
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
                ReviewFeedbackCountsDTO.NONE,
                null,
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
