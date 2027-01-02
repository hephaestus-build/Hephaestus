package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpResultSize;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewSignals;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewFeedbackCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.CommentsOffEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.QueueStallEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.ScopeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewHealthDTO.StoppedWorkflowsEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewQueueDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewTimeSharesDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewTimingDTO;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewTimingStageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflowState;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * A full page of each list tool fits the size budget of {@link McpResultSize}, with the largest rows that the
 * workspace can hold.
 */
@Tag("unit")
class McpListToolSizeTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant AT = Instant.parse("2026-11-30T12:00:00.123456Z");

    /** More than the release ships, because an organization can add its own. */
    private static final int WORKFLOWS = 30;

    /** GitHub's longest name with owner: an owner of 39 characters and a repository of 100. */
    private static final String LONGEST_REPOSITORY = "o".repeat(39) + "/" + "r".repeat(100);

    private static final String SLUG = "a-practice-slug-of-sixty-characters-which-is-long-for-a-slug";

    @Test
    void shouldFitAPageOfReviewsInTheBudgetWhenEachHasManyWorkflows() {
        var reviews = IntStream.range(0, ListReviewsTool.PAGE_SIZE)
                .mapToObj(index -> ListReviewsTool.row(JSON, summary(workflows(WORKFLOWS), List.of())))
                .toList();

        assertThat(McpResultSize.bytes(new ListReviewsTool.Result(reviews, 0, true, List.of())))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldFitAFullPageOfDisputesInTheBudget() {
        var match = new ReviewSignals.Match(
                UUID.randomUUID(),
                AT,
                "COMPLETE",
                Long.toString(Long.MAX_VALUE),
                Long.toString(Long.MAX_VALUE),
                Long.toString(Long.MAX_VALUE),
                UUID.randomUUID(),
                "COULD_NOT_DETERMINE",
                UUID.randomUUID());
        var page = new ReviewSignals.Page(Collections.nCopies(ListReviewsTool.PAGE_SIZE, match), List.of(), 0, true);
        assertThat(McpResultSize.bytes(page)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldFitAFullQueueHeadInTheBudgetWithLongItemReferences() {
        // A 255-character repository path exercises labels with nested GitLab subgroups.
        String repository = "group/" + "subgroup/".repeat(17) + "r".repeat(96);
        String number = "!" + Integer.MAX_VALUE;
        var item = new ItemRefDTO(
                Long.toString(Long.MAX_VALUE),
                "github.pull_request",
                null,
                null,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        Long.toString(Long.MAX_VALUE),
                        "github.pull_request",
                        ProviderReference.Origin.connection(1L, IntegrationKind.GITLAB, null),
                        new ProviderReference.Noun("work", "work"),
                        number,
                        "t".repeat(255),
                        null,
                        null,
                        null,
                        null,
                        null,
                        new ProviderReference.VisiblePlace(
                                "AVAILABLE",
                                "10",
                                "github.repository",
                                ProviderReference.Origin.connection(1L, IntegrationKind.GITLAB, null),
                                new ProviderReference.Noun("repository", "repositories"),
                                null,
                                null,
                                repository,
                                null,
                                null,
                                null,
                                null)));
        var rows = IntStream.range(0, 5)
                .mapToObj(index -> new ReviewQueueItemDTO(
                        UUID.randomUUID(), UUID.randomUUID(), ReviewJobStatus.QUEUED, item, AT, null))
                .toList();
        var queue =
                new ReviewQueueDTO(AT, Long.MAX_VALUE, Long.MAX_VALUE, AT, rows, Long.MAX_VALUE, Long.MAX_VALUE, 1e17);

        assertThat(McpResultSize.bytes(queue)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldFitEveryHealthProblemThatCanHoldTogetherInTheBudget() {
        long count = Long.MAX_VALUE;
        // A practice slug is at most 64 characters, and a problem names at most 20 practices.
        var stopped = new StoppedWorkflowsEvidenceDTO(count, Collections.nCopies(20, "s".repeat(64)));
        var result = new GetReviewHealthTool.Result(List.of(
                new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(count, Double.MAX_VALUE, 0, Double.MAX_VALUE),
                        "get_review_queue"),
                new Problem(Code.AUTOMATIC_REVIEWS_OFF, Severity.WARNING, stopped, "get_workflow_adoption"),
                new Problem(Code.NO_MODEL, Severity.CRITICAL, stopped, "get_workflow_adoption"),
                new Problem(Code.UNOFFERED_CAPABILITIES, Severity.WARNING, stopped, "get_workflow_adoption"),
                new Problem(Code.UNCAPTURABLE_READS, Severity.WARNING, stopped, "get_workflow_adoption"),
                new Problem(
                        Code.COMMENTS_OFF,
                        Severity.WARNING,
                        new CommentsOffEvidenceDTO(true),
                        "get_mentoring_settings"),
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
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                Long.MAX_VALUE));

        assertThat(McpResultSize.bytes(timing)).isLessThan(McpResultSize.BUDGET_BYTES);
    }

    @Test
    void shouldCountTheWorkflowsAndPracticesByStateInsteadOfListingThem() {
        var practices = List.of(
                practice(ReviewPracticeStage.DONE),
                practice(ReviewPracticeStage.WITHHELD),
                practice(ReviewPracticeStage.DONE),
                practice(ReviewPracticeStage.FAILED));

        var row = ListReviewsTool.row(JSON, summary(workflows(4), practices));
        assertThat(row).doesNotContainKeys("workflows", "practices");
        assertThat(row.get("workflowCounts"))
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Integer.class))
                .containsExactly(Map.entry("OPEN", 2), Map.entry("ANSWERED", 1), Map.entry("WITHHELD", 1));
        assertThat(row.get("practiceCounts"))
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Integer.class))
                .containsExactly(Map.entry("DONE", 2), Map.entry("WITHHELD", 1), Map.entry("FAILED", 1));
    }

    @Test
    void shouldCountNoPracticesForAReviewWithoutThem() {
        var row = ListReviewsTool.row(JSON, summary(List.of(), List.of()));
        assertThat(row).containsEntry("practiceCounts", Map.of()).containsEntry("workflowCounts", Map.of());
    }

    private static ReviewPracticeDTO practice(ReviewPracticeStage status) {
        return new ReviewPracticeDTO(SLUG, "A practice", null, null, status, null);
    }

    private static List<ReviewWorkflowDTO> workflows(int count) {
        var states = ReviewWorkflowState.values();
        return IntStream.range(0, count)
                .mapToObj(index -> new ReviewWorkflowDTO(
                        SLUG + index, SLUG, states[index % states.length], "A_REASON_CODE_THAT_IS_RATHER_LONG"))
                .toList();
    }

    private static ReviewSummaryDTO summary(List<ReviewWorkflowDTO> workflows, List<ReviewPracticeDTO> practices) {
        return new ReviewSummaryDTO(
                UUID.randomUUID(),
                ReviewContentState.SHOWN,
                ReviewKind.ITEM,
                new ItemRefDTO(
                        "1234567890",
                        "github.pull_request",
                        "1234567889",
                        null,
                        new ProviderReference.Visible(
                                "AVAILABLE",
                                "1234567890",
                                "github.pull_request",
                                ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                                new ProviderReference.Noun("work", "work"),
                                "#5747",
                                "t".repeat(256),
                                null,
                                "https://github.com/" + LONGEST_REPOSITORY + "/pull/5747",
                                null,
                                null,
                                null,
                                new ProviderReference.VisiblePlace(
                                        "AVAILABLE",
                                        "10",
                                        "github.repository",
                                        ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                                        new ProviderReference.Noun("repository", "repositories"),
                                        null,
                                        null,
                                        LONGEST_REPOSITORY,
                                        null,
                                        null,
                                        null,
                                        null))),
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
                workflows,
                practices,
                null,
                ReviewFeedbackCountsDTO.NONE,
                null,
                1,
                0,
                null,
                null,
                ReviewVersionKind.ITEM_REVISION,
                ReviewAudience.PERSONAL);
    }
}
