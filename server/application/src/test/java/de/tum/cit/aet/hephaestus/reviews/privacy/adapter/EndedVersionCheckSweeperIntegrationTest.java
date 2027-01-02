package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewTermination;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class EndedVersionCheckSweeperIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ItemRepository items;

    @Autowired
    private EndedVersionCheckSweeper sweeper;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ReviewTermination termination;

    @Autowired
    private TransactionTemplate transactions;

    private Scenario scm;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario(DefinitionTestFixtures.definition());
    }

    @Test
    void shouldDeleteTheResultsOfEndedVersionsAndKeepEveryOtherCheck() {
        BoardWork board = boardWork(scm);
        UUID deleted = version(board);
        ReviewCheck ofDeleted = boardCheck(board, deleted.toString());
        UUID expired = version(board);
        ReviewCheck ofExpired = boardCheck(board, expired.toString());
        ReviewCheck ofAvailable = boardCheck(board, version(board).toString());
        BoardWork removed = boardWork(scm);
        ReviewCheck ofRemovedBoard = boardCheck(removed, version(removed).toString());
        Scenario elsewhere = data.inAnotherWorkspace(scm);
        BoardWork theirs = boardWork(elsewhere);
        ReviewCheck theirCheck = boardCheck(theirs, version(theirs).toString());
        ReviewCheck ofWork = data.check(scm, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)));
        end(deleted);
        boards.expire(expired);
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_work WHERE id = ?", removed.boardId());
        double successes = runs("success");
        double affected = affectedRows();

        sweeper.sweepNow();

        for (ReviewCheck gone : new ReviewCheck[] {ofDeleted, ofExpired, ofRemovedBoard}) {
            assertThat(rows("review_check", "id", gone.getId())).isZero();
            assertThat(rows("finding", "check_id", gone.getId())).isZero();
            assertThat(said(gone.getReviewId())).isZero();
            assertThat(rows("review_item", "review_id", gone.getReviewId())).isZero();
            assertThat(rows("review", "id", gone.getReviewId())).isOne();
        }
        for (ReviewCheck kept : new ReviewCheck[] {ofAvailable, theirCheck})
            assertThat(said(kept.getReviewId()))
                    .as("the answer, the Finding and both quotes")
                    .isEqualTo(4);
        for (ReviewCheck kept : new ReviewCheck[] {ofAvailable, theirCheck, ofWork}) {
            assertThat(rows("review_check", "id", kept.getId())).isOne();
            assertThat(rows("review_item", "review_id", kept.getReviewId())).isOne();
        }
        assertThat(runs("success")).isEqualTo(successes + 1);
        assertThat(affectedRows()).isGreaterThan(affected);
        double afterCleanup = affectedRows();

        sweeper.sweepNow();

        assertThat(rows("review_check", "id", ofAvailable.getId())).isOne();
        assertThat(runs("success")).isEqualTo(successes + 2);
        assertThat(affectedRows()).isEqualTo(afterCleanup);
    }

    @Test
    void shouldKeepTheResultsAndSayThatWorkRemainsWhereItCannotBeSure() {
        BoardWork badId = boardWork(scm);
        ReviewCheck namesNoId = boardCheck(badId, "version-1");
        BoardWork shortened = boardWork(scm);
        UUID ended = UUID.fromString("01234567-89ab-4cde-8f01-234567890abc");
        boards.versionWithId(
                shortened.scenario().workspace(), shortened.boardId(), developer(shortened.scenario()), ended);
        // Java reads this shortened text as that ID. It names no version.
        ReviewCheck namesPartOfAnId = boardCheck(shortened, "1234567-89ab-4cde-8f01-234567890abc");
        end(ended);
        double incomplete = runs("incomplete");

        sweeper.sweepNow();

        for (ReviewCheck kept : new ReviewCheck[] {namesNoId, namesPartOfAnId})
            assertThat(rows("review_check", "id", kept.getId())).isOne();
        assertThat(runs("incomplete")).isEqualTo(incomplete + 1);
    }

    /** A trial keeps what it found in its report, which can quote the version that it read (ADR 0118). */
    @Test
    void shouldClearTheReportOfATrialOfAnEndedVersionAndKeepATrialOfAnAvailableOne() {
        BoardWork board = boardWork(scm);
        UUID ended = version(board);
        UUID ofEnded = trial(board, ended);
        UUID ofAvailable = trial(board, version(board));
        end(ended);

        sweeper.sweepNow();

        assertThat(rows("review", "report IS NULL AND id", ofEnded)).isOne();
        assertThat(rows("review", "report->'candidates'->0->>'summary' = 'a quote' AND id", ofAvailable))
                .isOne();
    }

    @Test
    void shouldWaitForAnOpenRunToEndBeforeItDeletes() {
        BoardWork board = boardWork(scm);
        UUID version = version(board);
        ReviewCheck check = data.check(
                board.scenario(), CheckOutcome.NOT_MET, hourAgo(), hourAgo(), version.toString(), ReviewStatus.RUNNING);
        long workspace = check.getWorkspaceId();
        UUID review = check.getReviewId();
        submitted(review);
        data.run(workspace, review, hourAgo(), hourAgo(), null);
        end(version);
        double incomplete = runs("incomplete");

        sweeper.sweepNow();

        assertThat(rows("review_check", "id", check.getId())).isOne();
        assertThat(runs("incomplete")).as("the sweep says that work remains").isEqualTo(incomplete + 1);

        transactions.executeWithoutResult(status -> termination.cancel(workspace, review));
        sweeper.sweepNow();

        assertThat(rows("review_check", "id", check.getId())).isZero();
    }

    private record BoardWork(Scenario scenario, long boardId) {}

    /** A captured board, and the item row that its reviews key on. */
    private BoardWork boardWork(Scenario s) {
        long board = BoardRows.board(s.workspace().getId());
        var item = items.findById(boards.item(s.workspace(), board)).orElseThrow();
        return new BoardWork(new Scenario(s.workspace(), s.account(), s.practice(), item), board);
    }

    private UUID version(BoardWork work) {
        return boards.version(work.scenario().workspace(), work.boardId(), developer(work.scenario()));
    }

    private ReviewCheck boardCheck(BoardWork work, String version) {
        ReviewCheck check = data.check(work.scenario(), CheckOutcome.NOT_MET, hourAgo(), hourAgo(), version);
        submitted(check.getReviewId());
        transactions.executeWithoutResult(status -> BoardAnswerRows.store(
                jdbc,
                check.getWorkspaceId(),
                check.getReviewId(),
                work.scenario().item().getId(),
                version,
                BoardStorageData.ELEMENT,
                "Nobody returns the cups",
                hourAgo()));
        return check;
    }

    /** The rows that hold what the review answered and found. */
    private static long said(UUID review) {
        UUID answer = BoardAnswerRows.answerOf(review);
        UUID finding = BoardAnswerRows.findingVersionOf(review);
        return Objects.requireNonNull(
                PostgreSQLTestContainer.ownerJdbc().queryForObject("""
                SELECT (SELECT count(*) FROM reviews.review_check WHERE id = ?)
                    + (SELECT count(*) FROM reviews.finding_version WHERE id = ?)
                    + (SELECT count(*) FROM reviews.evidence WHERE check_id = ? OR finding_version_id = ?)
                """, Long.class, answer, finding, answer, finding));
    }

    private void submitted(UUID review) {
        new BoardReviewRows(jdbc).asBoardReview(review);
    }

    private void end(UUID version) {
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_version WHERE id = ?", version);
    }

    /** An ended trial of the version, with a report that quotes it and no open run. */
    private UUID trial(BoardWork work, UUID version) {
        var trial = admissions.pending(work.scenario(), Instant.now(), null, version.toString(), ReviewOrigin.TRIAL);
        UUID review = trial.review().getId();
        submitted(review);
        fixtureRows
                .sql("UPDATE review_item SET state = 'TRIED' WHERE review_id = :review")
                .param("review", review)
                .update();
        fixtureRows
                .sql("UPDATE review SET status = 'COMPLETE', completed_at = now(), report = CAST(:report AS jsonb)"
                        + " WHERE id = :review")
                .param("report", "{\"schemaVersion\":1,\"candidates\":[{\"summary\":\"a quote\"}]}")
                .param("review", review)
                .update();
        return review;
    }

    private static long developer(Scenario s) {
        return Objects.requireNonNull(s.account().getId());
    }

    private static Instant hourAgo() {
        return Instant.now().minus(Duration.ofHours(1));
    }

    private long rows(String table, String column, UUID id) {
        return fixtureRows
                .sql("SELECT count(*) FROM " + table + " WHERE " + column + " = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    private double affectedRows() {
        var counter = registry.find(CoreMetrics.PRIVACY_JOB_AFFECTED)
                .tag("job", "board_result_cleanup")
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private double runs(String outcome) {
        return registry.get(CoreMetrics.PRIVACY_JOB_COMPLETED)
                .tag("job", "board_result_cleanup")
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
