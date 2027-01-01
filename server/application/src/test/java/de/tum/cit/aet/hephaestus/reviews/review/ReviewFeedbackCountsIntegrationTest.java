package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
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
    private JdbcClient jdbc;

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
        rows = new BoardReviewRows(jdbc);
        var at = Instant.now().minusSeconds(3600);
        older = data.check(scm, CheckOutcome.NOT_MET, at);
        newer = data.check(data.onOtherWork(scm), CheckOutcome.NOT_MET, at.plusSeconds(1));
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
            rows.feedbackAt(
                    check.getReviewId(),
                    check,
                    "ON_WORK",
                    "WITHHELD",
                    "ITEM_MERGED",
                    false,
                    i < 3 ? to : from.plusSeconds(7200));
        }

        var board = data.check(data.onOtherWork(scenario), CheckOutcome.MET, from.minusSeconds(1), from);
        rows.asBoardReview(board.getReviewId());
        var privateCheck = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.MET, from.minusSeconds(1));
        rows.feedbackAt(
                privateCheck.getReviewId(), privateCheck, "CONVERSATION", "WITHHELD", "ITEM_MERGED", false, from);
        data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.MET, to);

        var bucket = overview.overview(workspaceId, range).buckets().getFirst();
        assertThat(bucket.reviews()).isZero();
        assertThat(bucket.checks()).isNull();
        assertThat(bucket.feedback()).isNull();

        // A fifth piece makes the range large enough for feedback. Its personal check adds no practice.
        var personal = data.check(scenario, CheckOutcome.NOT_MET, from.minusSeconds(60));
        rows.feedbackAt(personal.getReviewId(), personal, "ON_WORK", "WITHHELD", "ITEM_MERGED", false, from);
        var report = overview.overview(workspaceId, range);
        assertThat(report.buckets().getFirst().feedback()).isNull();
        assertThat(report.practices()).singleElement().satisfies(practice -> {
            var feedback = practice.feedback();
            assertThat(feedback).isNotNull();
            assertThat(feedback.withheld()).isNull();
            assertThat(feedback.delivered()).isZero();
        });
        assertThat(counts.overview(workspaceId, from, to, new Long[] {from.getEpochSecond()})
                        .reviewsByPractice())
                .isEqualTo(Map.of(scenario.practice().getId(), 7));
    }

    @Test
    void shouldCountEachReviewOnceWhenItsResultAndFeedbackShareADay(@Autowired ReviewOverviewService overview) {
        var from = Instant.parse("2026-03-10T00:00:00Z");
        var range = new TimeRange(from, from.plusSeconds(86400));
        var local = data.scenario();
        long workspaceId = local.workspace().getId();
        var foreign = data.inAnotherWorkspace(local);
        withheld(data.operationalCheck(foreign, CheckOutcome.NOT_MET, from), "ON_WORK");
        for (int i = 0; i < 4; i++) {
            withheld(
                    data.operationalCheck(data.onOtherWork(local), CheckOutcome.NOT_MET, from.minusSeconds(1), from),
                    "ON_WORK");
        }

        // All four reviews started yesterday. Even the zero for reviews started today is withheld.
        var four = overview.overview(workspaceId, range);
        assertThat(four.buckets().getFirst().reviews()).isNull();
        assertThat(four.practices().getFirst().feedback()).isNull();

        // The bucket now has five reviews, but the practice still has only four.
        withheld(data.check(local, CheckOutcome.NOT_MET, from.minusSeconds(1), from), "ON_WORK");
        var five = overview.overview(workspaceId, range);
        assertThat(five.buckets().getFirst().reviews()).isZero();
        assertThat(five.practices().getFirst().feedback()).isNull();

        withheld(
                data.operationalCheck(data.onOtherWork(local), CheckOutcome.NOT_MET, from.minusSeconds(1), from),
                "ON_WORK");
        var shown = overview.overview(workspaceId, range);
        assertThat(shown.buckets().getFirst().checks()).isEqualTo(5);
        assertThat(shown.buckets().getFirst().feedback()).isEqualTo(6);
        assertThat(shown.practices())
                .singleElement()
                .satisfies(practice -> assertThat(practice.feedback())
                        .isNotNull()
                        .extracting(row -> row.withheld())
                        .isEqualTo(5));
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .reviewsByPractice())
                .isEqualTo(Map.of(local.practice().getId(), 5));

        for (int i = 0; i < 20; i++) {
            withheld(data.operationalCheck(data.onOtherWork(local), CheckOutcome.MET, from), "ON_WORK");
        }
        assertThat(counts.overview(workspaceId, range.from(), range.to(), new Long[] {from.getEpochSecond()})
                        .reviewsByPractice())
                .isEqualTo(Map.of(local.practice().getId(), 25));
        var larger = reads.measure(() -> overview.overview(workspaceId, range));
        assertThat(larger.sql())
                .filteredOn(sql -> sql.contains("practice_id"))
                .isNotEmpty()
                .allSatisfy(sql -> assertThat(sql).doesNotContainIgnoringCase("unnest("));
    }

    @Test
    void shouldCountOneReviewForEachPracticeWhenOnePieceLinksBothChecks(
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
        var piece = rows.feedback(review.getId(), first, "ON_WORK", "WITHHELD", "ITEM_MERGED", false);
        fixtureRows
                .sql("""
                INSERT INTO text_source(id, workspace_id, feedback_id, person_account_id, check_id, ordinal)
                VALUES (gen_random_uuid(), :ws, :piece, :person, :check, 1)
                """)
                .param("ws", workspaceId)
                .param("piece", piece)
                .param("person", person)
                .param("check", second.getId())
                .update();

        var figures = counts.overview(workspaceId, from, to, new Long[] {from.getEpochSecond()});
        assertThat(figures.reviewsByPractice()).isEqualTo(Map.of(first.getPracticeId(), 1, second.getPracticeId(), 1));
        assertThat(figures.states()).contains(new ReviewFeedbackCounts.StateCount(null, null, 1, 1));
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
            withheld(data.operationalCheck(data.onOtherWork(local), CheckOutcome.NOT_MET, from), "ON_WORK");
        }
        var fifth = data.operationalCheck(local, CheckOutcome.NOT_MET, from.minusSeconds(1));
        var writer = new TransactionTemplate(transactions);
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var feedback = mock(ReviewFeedbackCounts.class);
        when(feedback.overview(eq(workspaceId), eq(from), eq(range.to()), any(Long[].class)))
                .thenAnswer(call -> {
                    writer.executeWithoutResult(status -> rows.feedbackAt(
                            fifth.getReviewId(), fifth, "PRACTICE_PAGE", "WITHHELD", "ITEM_MERGED", false, from));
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
                .extracting(row -> row.withheld())
                .isEqualTo(5);
        assertThat(next.practices().getFirst().feedback())
                .isNotNull()
                .extracting(row -> row.withheld())
                .isEqualTo(5);
        assertThat(next.buckets().getFirst().feedback()).isEqualTo(5);
    }

    @Test
    void shouldCountFeedbackOnTheWorkAndThePracticePageButNoneOfAConversation() {
        withheld(older, "ON_WORK");
        withheld(older, "PRACTICE_PAGE");
        withheld(older, "CONVERSATION");

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), withheld(2)));
        assertThat(byCheck(older)).isEqualTo(Map.of(older.getId(), withheld(2)));
    }

    @Test
    void shouldCountOnlyTheReviewsAndResultsThatAreAskedFor() {
        withheld(older, "ON_WORK");
        withheld(newer, "ON_WORK");

        assertThat(byReview(older)).isEqualTo(Map.of(older.getReviewId(), withheld(1)));
        assertThat(byCheck(older)).isEqualTo(Map.of(older.getId(), withheld(1)));
    }

    @Test
    void shouldCountNoFeedbackOfAnotherWorkspace() {
        withheld(older, "ON_WORK");
        long other = data.scenario().workspace().getId();

        assertThat(counts.byReview(other, Set.of(older.getReviewId()))).isEmpty();
        assertThat(counts.byCheck(other, Set.of(older.getId()))).isEmpty();
    }

    @Test
    void shouldReadTheCountsOfAPageInOneIndexedStatement() {
        withheld(older, "ON_WORK");
        withheld(newer, "ON_WORK");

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

    private void withheld(ReviewCheck check, String destination) {
        rows.feedback(check.getReviewId(), check, destination, "WITHHELD", "ITEM_MERGED", false);
    }

    private static ReviewFeedbackCounts.Counts withheld(int count) {
        return new ReviewFeedbackCounts.Counts(0, 0, 0, count, 0, 0, 0);
    }
}
