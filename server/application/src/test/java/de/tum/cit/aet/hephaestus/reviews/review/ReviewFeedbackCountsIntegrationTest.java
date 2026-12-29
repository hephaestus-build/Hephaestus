package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Each condition of which feedback the review pages count, alone, for the counts per review and per result. */
class ReviewFeedbackCountsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewFeedbackCounts counts;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    private BoardReviewRows rows;
    private long ws;
    private Result older;
    private Result newer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        ws = scm.workspace().getId();
        rows = new BoardReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        older = data.result(scm, ResultOutcome.NOT_MET, at);
        newer = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, at.plusSeconds(1));
    }

    @Test
    void shouldCountResultsAndFeedbackAtTheirOwnTimesAcrossTheRangeBoundary(@Autowired ReviewOverviewService overview) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var to = Instant.parse("2026-03-11T00:00:00Z");
        var range = new TimeRange(from, to);
        var scenario = data.scenario();
        long workspaceId = scenario.workspace().getId();
        // Three reviews have only their result in the day. Four others have only their feedback in it.
        for (int i = 0; i < 7; i++) {
            var result = data.operationalResult(
                    data.onOtherWork(scenario),
                    ResultOutcome.NOT_MET,
                    from.minusSeconds(7200),
                    i < 3 ? from.plusSeconds(3600) : from.minusSeconds(3600));
            rows.feedbackAt(
                    result.getReviewId(),
                    result,
                    "ON_WORK",
                    "WITHHELD",
                    "ITEM_MERGED",
                    false,
                    i < 3 ? to : from.plusSeconds(7200));
        }

        var bucket =
                overview.overview(workspaceId, false, range, null).buckets().getFirst();
        assertThat(bucket.reviews()).isZero();
        assertThat(bucket.results()).isEqualTo(3);
        assertThat(bucket.feedback()).isEqualTo(4);

        // Feedback with a personal result counts in the total but adds no practice.
        var personal = data.result(scenario, ResultOutcome.NOT_MET, from.minusSeconds(60));
        rows.feedbackAt(personal.getReviewId(), personal, "ON_WORK", "WITHHELD", "ITEM_MERGED", false, from);
        var report = overview.overview(workspaceId, false, range, null);
        assertThat(report.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(report.practices()).singleElement().satisfies(practice -> {
            var feedback = practice.feedback();
            assertThat(feedback).isNotNull();
            assertThat(feedback.withheld()).isEqualTo(4);
            assertThat(feedback.delivered()).isZero();
        });
    }

    @Test
    void shouldExcludePersonalResultsAndOtherWorkspacesFromPracticeFeedback(@Autowired ReviewOverviewService overview) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var range = new TimeRange(from, from.plusSeconds(86400));
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        var foreign = data.inAnotherWorkspace(local);
        withheld(data.operationalResult(foreign, ResultOutcome.NOT_MET, from), "ON_WORK");
        for (int i = 0; i < 4; i++) {
            withheld(
                    data.operationalResult(data.onOtherWork(local), ResultOutcome.NOT_MET, from.minusSeconds(1), from),
                    "ON_WORK");
        }

        // All four reviews started yesterday.
        var four = overview.overview(workspaceId, false, range, null);
        assertThat(four.buckets().getFirst().reviews()).isZero();
        assertThat(four.practices().getFirst().feedback())
                .isNotNull()
                .extracting(row -> row.withheld())
                .isEqualTo(4);

        // The fifth piece counts in the bucket but has no staff result.
        withheld(data.result(local, ResultOutcome.NOT_MET, from.minusSeconds(1), from), "ON_WORK");
        var five = overview.overview(workspaceId, false, range, null);
        assertThat(five.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(five.practices().getFirst().feedback())
                .isNotNull()
                .extracting(row -> row.withheld())
                .isEqualTo(4);

        withheld(
                data.operationalResult(data.onOtherWork(local), ResultOutcome.NOT_MET, from.minusSeconds(1), from),
                "ON_WORK");
        var shown = overview.overview(workspaceId, false, range, null);
        assertThat(shown.buckets().getFirst().results()).isEqualTo(5);
        assertThat(shown.buckets().getFirst().feedback()).isEqualTo(6);
        assertThat(shown.practices())
                .singleElement()
                .satisfies(practice -> assertThat(practice.feedback())
                        .isNotNull()
                        .extracting(row -> row.withheld())
                        .isEqualTo(5));
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .states())
                .containsExactlyInAnyOrder(
                        new ReviewFeedbackCounts.StateCount(null, "WITHHELD", 6),
                        new ReviewFeedbackCounts.StateCount(local.practice().getId(), "WITHHELD", 5));
    }

    @Test
    void shouldCountFeedbackOnTheWorkAndThePracticePageButNoneOfAConversation() {
        withheld(older, "ON_WORK");
        withheld(older, "PRACTICE_PAGE");
        withheld(older, "CONVERSATION");

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), withheld(2)));
        assertThat(byResult(older)).isEqualTo(Map.of(older.getId(), withheld(2)));
    }

    @Test
    void shouldCountOnlyTheReviewsAndResultsThatAreAskedFor() {
        withheld(older, "ON_WORK");
        withheld(newer, "ON_WORK");

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), withheld(1)));
        assertThat(byResult(older)).isEqualTo(Map.of(older.getId(), withheld(1)));
    }

    @Test
    void shouldCountNoFeedbackOfAnotherWorkspace() {
        withheld(older, "ON_WORK");
        long other = data.scenario().workspace().getId();

        assertThat(counts.byReview(other, Set.of(older.getReviewId()))).isEmpty();
        assertThat(counts.byResult(other, Set.of(older.getId()))).isEmpty();
    }

    @Test
    void shouldReadTheCountsOfAPageInOneIndexedStatement() {
        withheld(older, "ON_WORK");
        withheld(newer, "ON_WORK");

        var ofReviews = reads.measure(() -> byReview(older, newer));
        var ofResults = reads.measure(() -> byResult(older, newer));

        assertThat(ofReviews.cost().statements()).isOne();
        assertThat(ofResults.cost().statements()).isOne();
        assertThat(plans.fullScans(ofReviews.sql())).isEmpty();
        assertThat(plans.fullScans(ofResults.sql())).isEmpty();
    }

    private Map<UUID, ReviewFeedbackCounts.Counts> byReview(Result... results) {
        return counts.byReview(
                ws, Set.of(results).stream().map(Result::getReviewId).toList());
    }

    private Map<UUID, ReviewFeedbackCounts.Counts> byResult(Result... results) {
        return counts.byResult(ws, Set.of(results).stream().map(Result::getId).toList());
    }

    private void withheld(Result result, String destination) {
        rows.feedback(result.getReviewId(), result, destination, "WITHHELD", "ITEM_MERGED", false);
    }

    private static ReviewFeedbackCounts.Counts withheld(int count) {
        return new ReviewFeedbackCounts.Counts(0, 0, 0, count, 0, 0, 0);
    }
}
