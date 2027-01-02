package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Each condition of which feedback the review pages count, alone, for the counts per review and per check. */
class ReviewFeedbackCountsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewFeedbackCounts counts;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    private long ws;
    private Review older;
    private Review newer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        ws = scm.workspace().getId();
        var at = Instant.now().minusSeconds(3600);
        older = operational(scm, Outcome.NOT_MET, at);
        newer = operational(data.onOtherWork(scm), Outcome.NOT_MET, at.plusSeconds(1));
    }

    @Test
    void shouldCountDistinctReviewsAcrossTheRangeBoundary(@Autowired ReviewOverviewService overview) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var to = Instant.parse("2026-03-11T00:00:00Z");
        var range = new TimeRange(from, to);
        var scenario = data.scenario();
        long workspaceId = scenario.workspace().getId();
        // Three reviews have only their check in the day. Four others have only their feedback in it.
        for (int i = 0; i < 7; i++) {
            var check = operational(
                    data.onOtherWork(scenario),
                    Outcome.NOT_MET,
                    from.minusSeconds(7200),
                    i < 3 ? from.plusSeconds(3600) : from.minusSeconds(3600));
            data.commentAt(check, i < 3 ? to : from.plusSeconds(7200));
        }

        data.answered(
                data.onOtherWork(scenario),
                from.minusSeconds(1),
                from,
                ReviewAudience.BOARD,
                Outcome.MET,
                List.of(scenario.practice()));

        operational(data.onOtherWork(scenario), Outcome.MET, to);

        var bucket = fixtureSql
                .asWorkspaceCaller(overview)
                .overview(workspaceId, range)
                .buckets()
                .getFirst();
        assertThat(bucket.reviews()).isZero();
        assertThat(bucket.checks()).isNull();
        assertThat(bucket.feedback()).isNull();

        // A personal review cannot make the shared group large enough to show.
        var personal = data.answered(scenario, from.minusSeconds(60), ReviewAudience.PERSONAL);
        data.commentAt(personal, from);
        var report = fixtureSql.asWorkspaceCaller(overview).overview(workspaceId, range);
        assertThat(report.buckets().getFirst().feedback()).isNull();
        assertThat(report.practices())
                .singleElement()
                .satisfies(practice -> assertThat(practice.feedback()).isNull());
        assertThat(counts.overview(workspaceId, from, to, new Long[] {from.getEpochSecond()})
                        .reviewsByPractice())
                .isEqualTo(Map.of(scenario.practice().key(), 7));
    }

    @Test
    void shouldCountEachReviewOnceWhenItsCheckAndFeedbackShareADay(@Autowired ReviewOverviewService overview) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var range = new TimeRange(from, from.plusSeconds(86400));
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        var foreign = data.inAnotherWorkspace(local);
        data.commentAt(operational(foreign, Outcome.NOT_MET, from), from);
        for (int i = 0; i < 4; i++) {
            data.commentAt(operational(data.onOtherWork(local), Outcome.NOT_MET, from.minusSeconds(1), from), from);
        }

        // All four reviews started yesterday. Even the zero for reviews started today is withheld.
        var four = fixtureSql.asWorkspaceCaller(overview).overview(workspaceId, range);
        assertThat(four.buckets().getFirst().reviews()).isNull();
        assertThat(four.practices().getFirst().feedback()).isNull();

        // A personal review with a receipt must not change the public count.
        data.commentAt(
                data.answered(
                        local,
                        from.minusSeconds(1),
                        from,
                        ReviewAudience.PERSONAL,
                        Outcome.NOT_MET,
                        List.of(local.practice())),
                from);
        var stillFour = fixtureSql.asWorkspaceCaller(overview).overview(workspaceId, range);
        assertThat(stillFour.buckets().getFirst().reviews()).isNull();
        assertThat(stillFour.practices().getFirst().feedback()).isNull();

        data.commentAt(operational(data.onOtherWork(local), Outcome.NOT_MET, from.minusSeconds(1), from), from);
        var shown = fixtureSql.asWorkspaceCaller(overview).overview(workspaceId, range);
        assertThat(shown.buckets().getFirst().checks()).isEqualTo(5);
        assertThat(shown.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(shown.practices())
                .singleElement()
                .satisfies(practice -> assertThat(practice.feedback())
                        .isNotNull()
                        .extracting(row -> row.delivered())
                        .isEqualTo(5));
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .reviewsByPractice())
                .isEqualTo(Map.of(local.practice().key(), 5));

        for (int i = 0; i < 20; i++) {
            operational(data.onOtherWork(local), Outcome.MET, from);
        }
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .reviewsByPractice())
                .isEqualTo(Map.of(local.practice().key(), 25));
        var larger = reads.measure(() -> fixtureSql.asWorkspaceCaller(overview).overview(workspaceId, range));
        assertThat(larger.sql())
                .filteredOn(sql -> sql.contains("criterion_learning"))
                .isNotEmpty()
                .allSatisfy(sql -> assertThat(sql).doesNotContainIgnoringCase("unnest("));
    }

    @Test
    void shouldCountOneReviewForEachPracticeEvenWithoutFeedback(@Autowired ReviewOverviewRepository overview) {
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var to = from.plusSeconds(86400);
        var first = local.practice();
        var second = data.onOtherPractice(local).practice();
        data.answered(local, from, from, ReviewAudience.OPERATIONAL, Outcome.MET, List.of(first, second));

        var figures = counts.overview(workspaceId, from, to, new Long[] {from.getEpochSecond()});
        assertThat(figures.reviewsByPractice()).isEqualTo(Map.of(first.key(), 1, second.key(), 1));
        assertThat(figures.states()).contains(new ReviewFeedbackCounts.StateCount(null, null, 0, 0));
        assertThat(fixtureSql.asWorkspaceCaller(overview).checkReviews(workspaceId, from, to))
                .isOne();
    }

    @Test
    void shouldKeepOneSnapshotWhenFeedbackCommitsAfterTheOutcomeRead(
            @Autowired ReviewOverviewService overview,
            @Autowired ReviewOverviewRepository repository,
            @Autowired LearningEntries practices,
            @Autowired PlatformTransactionManager transactions,
            @Autowired AutowireCapableBeanFactory beans) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var range = new TimeRange(from, from.plusSeconds(86400));
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        for (int i = 0; i < 4; i++) {
            data.commentAt(operational(data.onOtherWork(local), Outcome.NOT_MET, from), from);
        }
        var fifth = operational(local, Outcome.NOT_MET, from.minusSeconds(1));
        var writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var feedback = mock(ReviewFeedbackCounts.class);
        when(feedback.overview(eq(workspaceId), eq(from), eq(range.to()), any(Long[].class)))
                .thenAnswer(call -> {
                    writer.executeWithoutResult(status -> data.commentAt(fifth, from));
                    return counts.overview(workspaceId, from, range.to(), call.getArgument(3));
                });
        // Let Spring apply the service's transaction settings to this read with an intervening commit.
        var reader = (ReviewOverviewService) beans.initializeBean(
                new ReviewOverviewService(repository, feedback, practices, Clock.systemUTC()), "overviewWithWriter");

        var first = fixtureSql.asWorkspaceCaller(reader).overview(workspaceId, range);
        assertThat(first.feedback()).isNull();
        assertThat(first.practices().getFirst().feedback()).isNull();
        assertThat(first.buckets().getFirst().feedback()).isNull();

        var next = fixtureSql.asWorkspaceCaller(overview).overview(workspaceId, range);
        assertThat(next.checks()).isNull();
        assertThat(next.feedback())
                .isNotNull()
                .extracting(row -> row.delivered())
                .isEqualTo(5);
        assertThat(next.practices().getFirst().feedback())
                .isNotNull()
                .extracting(row -> row.delivered())
                .isEqualTo(5);
        assertThat(next.buckets().getFirst().feedback()).isEqualTo(5);
    }

    @Test
    void shouldCountOnlyTheConfirmedReceiptOnTheWork() {
        var finding = data.commentAt(older, older.getOrderedAt());
        assertThat(byReview(older)).isEqualTo(Map.of(older.getId(), delivered(1)));
        assertThat(byCheck(older)).isEqualTo(Map.of(BoardAnswerRows.answerOf(older.getId()), delivered(1)));
        data.removeComment(older, finding);
        // Withdrawal does not rewrite the fact that the comment was delivered.
        assertThat(byCheck(older)).isEqualTo(Map.of(BoardAnswerRows.answerOf(older.getId()), delivered(1)));
    }

    @Test
    void shouldCountOnlyTheReviewsAndChecksThatAreAskedFor() {
        data.commentAt(older, older.getOrderedAt());
        data.commentAt(newer, newer.getOrderedAt());

        assertThat(byReview(older)).isEqualTo(Map.of(older.getId(), delivered(1)));
        assertThat(byCheck(older)).isEqualTo(Map.of(BoardAnswerRows.answerOf(older.getId()), delivered(1)));
    }

    @Test
    void shouldCountNoFeedbackOfAnotherWorkspace() {
        data.commentAt(older, older.getOrderedAt());
        long other = data.scenario().workspace().getId();

        assertThat(counts.byReview(other, Set.of(older.getId()))).isEmpty();
        assertThat(counts.byCheck(other, Set.of(BoardAnswerRows.answerOf(older.getId()))))
                .isEmpty();
    }

    @Test
    void shouldReadTheCountsOfAPageInOneIndexedStatement() {
        data.commentAt(older, older.getOrderedAt());
        data.commentAt(newer, newer.getOrderedAt());

        var ofReviews = reads.measure(() -> byReview(older, newer));
        var ofChecks = reads.measure(() -> byCheck(older, newer));

        assertThat(ofReviews.sql()).filteredOn(sql -> !bindsTheWorkspace(sql)).hasSize(1);
        assertThat(ofChecks.sql()).filteredOn(sql -> !bindsTheWorkspace(sql)).hasSize(1);
        assertThat(plans.fullScans(ofReviews.sql())).isEmpty();
        assertThat(plans.fullScans(ofChecks.sql())).isEmpty();
    }

    /** Whether the statement tells row security which workspace reads. It reads no row of the page. */
    private static boolean bindsTheWorkspace(String sql) {
        return sql.contains("hephaestus.owner_workspace");
    }

    private Review operational(Scenario scenario, Outcome outcome, Instant at) {
        return operational(scenario, outcome, at, at);
    }

    private Review operational(Scenario scenario, Outcome outcome, Instant orderedAt, Instant at) {
        return data.answered(
                scenario, orderedAt, at, ReviewAudience.OPERATIONAL, outcome, List.of(scenario.practice()));
    }

    private Map<UUID, ReviewFeedbackCounts.Counts> byReview(Review... checks) {
        return counts.byReview(ws, Set.of(checks).stream().map(Review::getId).toList());
    }

    private Map<UUID, ReviewFeedbackCounts.Counts> byCheck(Review... checks) {
        return counts.byCheck(
                ws,
                Set.of(checks).stream()
                        .map(Review::getId)
                        .map(BoardAnswerRows::answerOf)
                        .toList());
    }

    private static ReviewFeedbackCounts.Counts delivered(int count) {
        return new ReviewFeedbackCounts.Counts(0, count, 0, 0, 0, 0, 0);
    }
}
