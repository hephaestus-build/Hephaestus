package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class EndedVersionResultSweeperIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ItemRepository items;

    @Autowired
    private EndedVersionResultSweeper sweeper;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private BoardStorageData boards;

    private Scenario scm;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario(DefinitionTestFixtures.definition());
    }

    @Test
    void shouldDeleteTheResultsOfEndedVersionsAndKeepEveryOtherResult() {
        BoardWork board = boardWork(scm);
        UUID deleted = version(board);
        Result ofDeleted = boardResult(board, deleted.toString());
        UUID expired = version(board);
        Result ofExpired = boardResult(board, expired.toString());
        Result ofAvailable = boardResult(board, version(board).toString());
        BoardWork removed = boardWork(scm);
        Result ofRemovedBoard = boardResult(removed, version(removed).toString());
        Scenario elsewhere = data.inAnotherWorkspace(scm);
        BoardWork theirs = boardWork(elsewhere);
        Result theirResult = boardResult(theirs, version(theirs).toString());
        Result ofWork = data.result(scm, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)));
        end(deleted);
        boards.expire(expired);
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_work WHERE id = ?", removed.boardId());
        double successes = runs("success");
        double affected = affectedRows();

        sweeper.sweepNow();

        for (Result gone : new Result[] {ofDeleted, ofExpired, ofRemovedBoard}) {
            assertThat(rows("result", "id", gone.getId())).isZero();
            assertThat(rows("sighting", "result_id", gone.getId())).isZero();
            assertThat(rows("review_item", "review_id", gone.getReviewId())).isZero();
            assertThat(rows("review", "id", gone.getReviewId())).isOne();
        }
        for (Result kept : new Result[] {ofAvailable, theirResult, ofWork}) {
            assertThat(rows("result", "id", kept.getId())).isOne();
            assertThat(rows("review_item", "review_id", kept.getReviewId())).isOne();
        }
        assertThat(runs("success")).isEqualTo(successes + 1);
        assertThat(affectedRows()).isGreaterThan(affected);
        double afterCleanup = affectedRows();

        sweeper.sweepNow();

        assertThat(rows("result", "id", ofAvailable.getId())).isOne();
        assertThat(runs("success")).isEqualTo(successes + 2);
        assertThat(affectedRows()).isEqualTo(afterCleanup);
    }

    @Test
    void shouldKeepTheResultsAndSayThatWorkRemainsWhereItCannotBeSure() {
        BoardWork badId = boardWork(scm);
        Result namesNoId = boardResult(badId, "version-1");
        BoardWork shortened = boardWork(scm);
        UUID ended = UUID.fromString("01234567-89ab-4cde-8f01-234567890abc");
        boards.versionWithId(
                shortened.scenario().workspace(), shortened.boardId(), developer(shortened.scenario()), ended);
        // Java reads this shortened text as that ID. It names no version.
        Result namesPartOfAnId = boardResult(shortened, "1234567-89ab-4cde-8f01-234567890abc");
        end(ended);
        double incomplete = runs("incomplete");

        sweeper.sweepNow();

        for (Result kept : new Result[] {namesNoId, namesPartOfAnId})
            assertThat(rows("result", "id", kept.getId())).isOne();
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
    void shouldWaitForTheOpenRunOfAReviewToEndBeforeItDeletes() {
        BoardWork board = boardWork(scm);
        UUID version = version(board);
        Result result = boardResult(board, version.toString());
        UUID run = data.run(result.getWorkspaceId(), result.getReviewId(), hourAgo(), hourAgo(), null);
        end(version);

        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isOne();

        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE review_assignment SET ended_at = now() WHERE run_id = ?", run);
        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isZero();
    }

    @Test
    void shouldWaitForAnOpenRunToEndBeforeItDeletes() {
        BoardWork board = boardWork(scm);
        UUID version = version(board);
        Result result = boardResult(board, version.toString());
        UUID run = data.run(result.getWorkspaceId(), result.getReviewId(), hourAgo(), hourAgo(), null);
        end(version);

        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isOne();

        jdbc.sql("UPDATE review_assignment SET ended_at = now() WHERE run_id = :id")
                .param("id", run)
                .update();
        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isZero();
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

    private Result boardResult(BoardWork work, String version) {
        Result result = data.result(work.scenario(), ResultOutcome.NOT_MET, hourAgo(), hourAgo(), version);
        submitted(result.getReviewId());
        return result;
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
        admissions.removeRuntime(trial);
        UUID review = trial.review().getId();
        submitted(review);
        jdbc.sql("UPDATE review_item SET state = 'TRIED' WHERE review_id = :review")
                .param("review", review)
                .update();
        jdbc.sql("UPDATE review SET status = 'COMPLETE', completed_at = now(), report = CAST(:report AS jsonb)"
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
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + column + " = :id")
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
