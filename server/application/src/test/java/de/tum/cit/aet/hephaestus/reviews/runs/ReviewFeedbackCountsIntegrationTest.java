package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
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
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlReadMeasurement reads;

    private BoardReviewRows rows;
    private long ws;
    private ReviewCheck older;
    private ReviewCheck newer;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        var scm = data.scenario();
        ws = scm.workspace().getId();
        rows = new BoardReviewRows(fixtureRows);
        var at = Instant.now().minusSeconds(3600);
        older = data.operationalCheck(scm, CheckOutcome.NOT_MET, at);
        newer = data.operationalCheck(data.onOtherWork(scm), CheckOutcome.NOT_MET, at.plusSeconds(1));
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
            var check = data.operationalCheck(
                    data.onOtherWork(scenario),
                    CheckOutcome.NOT_MET,
                    from.minusSeconds(7200),
                    i < 3 ? from.plusSeconds(3600) : from.minusSeconds(3600));
            data.commentAt(check, i < 3 ? to : from.plusSeconds(7200));
        }

        var board = data.check(data.onOtherWork(scenario), CheckOutcome.MET, from.minusSeconds(1), from);
        rows.asBoardReview(board.getReviewId());

        data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.MET, to);

        var bucket = overview.overview(workspaceId, range).buckets().getFirst();
        assertThat(bucket.reviews()).isZero();
        assertThat(bucket.checks()).isNull();
        assertThat(bucket.feedback()).isNull();

        // A personal review cannot make the shared group large enough to show.
        var personal = data.check(scenario, CheckOutcome.NOT_MET, from.minusSeconds(60));
        data.commentAt(personal, from);
        var report = overview.overview(workspaceId, range);
        assertThat(report.buckets().getFirst().feedback()).isNull();
        assertThat(report.practices()).singleElement().satisfies(practice -> {
            var feedback = practice.feedback();
            assertThat(feedback).isNotNull();
            assertThat(feedback.delivered()).isNull();
            assertThat(feedback.withheld()).isZero();
        });
        assertThat(counts.overview(workspaceId, from, to, new Long[] {from.getEpochSecond()})
                        .reviewsOf(
                                scenario.practice().getId(), scenario.practice().getSlug()))
                .isEqualTo(7);
    }

    @Test
    void shouldCountEachReviewOnceWhenItsCheckAndFeedbackShareADay(@Autowired ReviewOverviewService overview) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var range = new TimeRange(from, from.plusSeconds(86400));
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        var foreign = data.inAnotherWorkspace(local);
        data.commentAt(data.operationalCheck(foreign, CheckOutcome.NOT_MET, from), from);
        for (int i = 0; i < 4; i++) {
            data.commentAt(
                    data.operationalCheck(data.onOtherWork(local), CheckOutcome.NOT_MET, from.minusSeconds(1), from),
                    from);
        }

        // All four reviews started yesterday. Even the zero for reviews started today is withheld.
        var four = overview.overview(workspaceId, range);
        assertThat(four.buckets().getFirst().reviews()).isNull();
        assertThat(four.practices().getFirst().feedback()).isNull();

        // A personal review with a receipt must not change the public count.
        data.commentAt(data.check(local, CheckOutcome.NOT_MET, from.minusSeconds(1), from), from);
        var stillFour = overview.overview(workspaceId, range);
        assertThat(stillFour.buckets().getFirst().reviews()).isNull();
        assertThat(stillFour.practices().getFirst().feedback()).isNull();

        data.commentAt(
                data.operationalCheck(data.onOtherWork(local), CheckOutcome.NOT_MET, from.minusSeconds(1), from), from);
        var shown = overview.overview(workspaceId, range);
        assertThat(shown.buckets().getFirst().checks()).isEqualTo(5);
        assertThat(shown.buckets().getFirst().feedback()).isEqualTo(5);
        assertThat(shown.practices())
                .singleElement()
                .satisfies(practice -> assertThat(practice.feedback())
                        .isNotNull()
                        .extracting(row -> row.delivered())
                        .isEqualTo(5));
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .reviewsOf(local.practice().getId(), local.practice().getSlug()))
                .isEqualTo(5);

        for (int i = 0; i < 20; i++) {
            data.operationalCheck(data.onOtherWork(local), CheckOutcome.MET, from);
        }
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .reviewsOf(local.practice().getId(), local.practice().getSlug()))
                .isEqualTo(25);
        var larger = reads.measure(() -> overview.overview(workspaceId, range));
        assertThat(larger.sql())
                .filteredOn(sql -> sql.contains("practice_id"))
                .isNotEmpty()
                .allSatisfy(sql -> assertThat(sql).doesNotContainIgnoringCase("unnest("));
    }

    @Test
    void shouldCountOneReviewForEachPracticeEvenWithoutFeedback(
            @Autowired CheckRepository checks, @Autowired ReviewOverviewRepository overview) {
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var to = from.plusSeconds(86400);
        var template = data.check(local, CheckOutcome.MET, from);
        long person = Objects.requireNonNull(local.account().getId());
        var review = data.continuingReview(local, person, 0, 2);
        rows.audience(review.getId(), ReviewAudience.OPERATIONAL);
        // Give both pinned practices a check for the same version of the work.
        var ids = fixtureRows
                .sql("""
                INSERT INTO review_check
                SELECT copy.* FROM review_check r
                JOIN review_practice p ON p.workspace_id=r.workspace_id AND p.review_id=:review
                CROSS JOIN LATERAL jsonb_populate_record(r, jsonb_build_object(
                    'id', gen_random_uuid(), 'review_id', p.review_id, 'revision', CAST(:version AS text),
                    'practice_id', p.practice_id, 'practice_version_id', p.practice_version_id)) copy
                WHERE r.workspace_id=:ws AND r.id=:template
                RETURNING id
                """)
                .param("ws", workspaceId)
                .param("template", template.getId())
                .param("review", review.getId())
                .param("version", review.getItemVersion())
                .query(UUID.class)
                .list();
        assertThat(ids).hasSize(2);
        var first = checks.findByIdAndWorkspaceId(ids.getFirst(), workspaceId).orElseThrow();
        var second = checks.findByIdAndWorkspaceId(ids.getLast(), workspaceId).orElseThrow();

        var figures = counts.overview(workspaceId, from, to, new Long[] {from.getEpochSecond()});
        assertThat(figures.practices())
                .containsExactlyInAnyOrder(
                        new ReviewFeedbackCounts.PracticeReview(first.getPracticeId(), null, review.getId()),
                        new ReviewFeedbackCounts.PracticeReview(second.getPracticeId(), null, review.getId()));
        assertThat(figures.states()).contains(new ReviewFeedbackCounts.StateCount(null, null, 0, 0));
        assertThat(overview.checkReviews(workspaceId, from, to)).isOne();
    }

    @Test
    void shouldKeepOneSnapshotWhenFeedbackCommitsAfterTheOutcomeRead(
            @Autowired ReviewOverviewService overview,
            @Autowired ReviewOverviewRepository repository,
            @Autowired ReviewPracticeQueries practices,
            @Autowired PlatformTransactionManager transactions,
            @Autowired AutowireCapableBeanFactory beans) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var range = new TimeRange(from, from.plusSeconds(86400));
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        for (int i = 0; i < 4; i++) {
            data.commentAt(data.operationalCheck(data.onOtherWork(local), CheckOutcome.NOT_MET, from), from);
        }
        var fifth = data.operationalCheck(local, CheckOutcome.NOT_MET, from.minusSeconds(1));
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

        var first = reader.overview(workspaceId, range);
        assertThat(first.feedback()).isNull();
        assertThat(first.practices().getFirst().feedback()).isNull();
        assertThat(first.buckets().getFirst().feedback()).isNull();

        var next = overview.overview(workspaceId, range);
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
        var finding = data.commentAt(older, older.getRecordedAt());
        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), delivered(1)));
        assertThat(byCheck(older)).isEqualTo(Map.of(older.getId(), delivered(1)));
        data.removeComment(older, finding);
        // Withdrawal does not rewrite the fact that the comment was delivered.
        assertThat(byCheck(older)).isEqualTo(Map.of(older.getId(), delivered(1)));
    }

    @Test
    void shouldCountOnlyTheReviewsAndChecksThatAreAskedFor() {
        data.commentAt(older, older.getRecordedAt());
        data.commentAt(newer, newer.getRecordedAt());

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), delivered(1)));
        assertThat(byCheck(older)).isEqualTo(Map.of(older.getId(), delivered(1)));
    }

    @Test
    void shouldCountNoFeedbackOfAnotherWorkspace() {
        data.commentAt(older, older.getRecordedAt());
        long other = data.scenario().workspace().getId();

        assertThat(counts.byReview(other, Set.of(older.getReviewId()))).isEmpty();
        assertThat(counts.byCheck(other, Set.of(older.getId()))).isEmpty();
    }

    @Test
    void shouldReadTheCountsOfAPageInOneIndexedStatement() {
        data.commentAt(older, older.getRecordedAt());
        data.commentAt(newer, newer.getRecordedAt());

        var ofReviews = reads.measure(() -> byReview(older, newer));
        var ofChecks = reads.measure(() -> byCheck(older, newer));

        assertThat(ofReviews.cost().statements()).isOne();
        assertThat(ofChecks.cost().statements()).isOne();
        assertThat(plans.fullScans(ofReviews.sql())).isEmpty();
        assertThat(plans.fullScans(ofChecks.sql())).isEmpty();
    }

    private Map<UUID, ReviewFeedbackCounts.Counts> byReview(ReviewCheck... checks) {
        return counts.byReview(
                ws, Set.of(checks).stream().map(ReviewCheck::getReviewId).toList());
    }

    private Map<UUID, ReviewFeedbackCounts.Counts> byCheck(ReviewCheck... checks) {
        return counts.byCheck(
                ws, Set.of(checks).stream().map(ReviewCheck::getId).toList());
    }

    private static ReviewFeedbackCounts.Counts delivered(int count) {
        return new ReviewFeedbackCounts.Counts(0, count, 0, 0, 0, 0, 0);
    }
}
