package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class EndedVersionResultSweeperIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ResultRepository results;

    @Autowired
    private EndedVersionResultSweeper sweeper;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private TransactionTemplate transactions;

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
        Result ofDeleted = closed(boardResult(board, deleted.toString()));
        UUID expired = version(board);
        Result ofExpired = closed(boardResult(board, expired.toString()));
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

        sweeper.sweepNow();

        for (Result gone : new Result[] {ofDeleted, ofExpired, ofRemovedBoard}) {
            assertThat(rows("result", "id", gone.getId())).isZero();
            assertThat(rows("problem", "result_id", gone.getId())).isZero();
            assertThat(rows("review_item", "review_id", gone.getReviewId())).isZero();
            assertThat(rows("review", "id", gone.getReviewId())).isOne();
        }
        for (Result kept : new Result[] {ofAvailable, theirResult, ofWork}) {
            assertThat(rows("result", "id", kept.getId())).isOne();
            assertThat(rows("review_item", "review_id", kept.getReviewId())).isOne();
        }
        assertThat(runs("success")).isEqualTo(successes + 1);

        sweeper.sweepNow();

        assertThat(rows("result", "id", ofAvailable.getId())).isOne();
        assertThat(runs("success")).isEqualTo(successes + 2);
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

    @Test
    void shouldClearWhatCanStillQuoteAnEndedVersionAndKeepTheRest() {
        BoardWork board = boardWork(scm);
        UUID ended = version(board);
        UUID refused = pendingReview(board, ended, "WITHHELD", "ROLE_UNAVAILABLE");
        UUID settled = job(scm.workspace().getId(), refused, "DONE");
        UUID available = version(board);
        UUID ofAvailable = pendingReview(board, available, "LISTED", null);
        UUID kept = job(scm.workspace().getId(), ofAvailable, "DONE");
        end(ended);
        double successes = runs("success");

        sweeper.sweepNow();

        assertThat(rows("review_job", "output IS NULL AND id", settled)).isOne();
        assertThat(rows("review_item", "state = 'LISTED' AND review_id", ofAvailable))
                .isOne();
        assertThat(rows("review_job", "output IS NOT NULL AND id", kept)).isOne();
        assertThat(runs("success")).isEqualTo(successes + 1);
    }

    /** A cancelled job stores no output, so the copy of the work that it kept is all that still quotes the version. */
    @Test
    void shouldDeleteTheCopyThatACancelledJobKeptOfAnEndedVersion() {
        BoardWork board = boardWork(scm);
        UUID ended = version(board);
        UUID cancelled = cancelledJobWithCopy(pendingReview(board, ended, "WITHHELD", "VERSION_UNAVAILABLE"), "DONE");
        UUID unsettled =
                cancelledJobWithCopy(pendingReview(board, ended, "WITHHELD", "VERSION_UNAVAILABLE"), "PENDING");
        UUID ofAvailable = cancelledJobWithCopy(pendingReview(board, version(board), "LISTED", null), "DONE");
        end(ended);

        sweeper.sweepNow();

        assertThat(rows("review_composition_basis", "job_id", cancelled)).isZero();
        assertThat(rows("review_composition_basis", "job_id", unsettled))
                .as("a job that is not settled keeps its copy")
                .isOne();
        assertThat(rows("review_composition_basis", "job_id", ofAvailable))
                .as("the version is still available")
                .isOne();

        keepCopy(cancelled);
        sweeper.sweepNow();
        assertThat(rows("review_composition_basis", "job_id", cancelled))
                .as("a copy alone makes the review due")
                .isZero();
    }

    @Test
    void shouldClearTheOutcomeOfAnEndedVersionWithoutAnOutput() {
        BoardWork board = boardWork(scm);
        UUID ended = version(board);
        UUID settled =
                job(scm.workspace().getId(), pendingReview(board, ended, "WITHHELD", "VERSION_UNAVAILABLE"), "DONE");
        UUID kept = job(scm.workspace().getId(), pendingReview(board, version(board), "LISTED", null), "DONE");
        end(ended);
        sweeper.sweepNow();
        for (UUID job : List.of(settled, kept))
            jdbc.sql("UPDATE review_job SET output = NULL, outcome = 'AUTHORITY_CHANGED' WHERE id = :id")
                    .param("id", job)
                    .update();

        sweeper.sweepNow();

        String held = "outcome IS NOT NULL AND id";
        assertThat(rows("review_job", held, settled)).isZero();
        assertThat(rows("review_job", held, kept))
                .as("the version is still available")
                .isOne();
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
    void shouldWaitForAReviewJobToSettleBeforeItDeletes() {
        BoardWork board = boardWork(scm);
        UUID version = version(board);
        Result result = boardResult(board, version.toString());
        UUID job = job(result.getWorkspaceId(), result.getReviewId(), "PENDING");
        end(version);

        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isOne();
        assertThat(rows("review_job", "output IS NOT NULL AND id", job)).isOne();

        jdbc.sql("UPDATE review_job SET processing_status = 'DONE' WHERE id = :id")
                .param("id", job)
                .update();
        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isZero();
        assertThat(rows("review_job", "output IS NULL AND id", job)).isOne();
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

    /** One open result per practice and item: end an earlier one before the next version's result. */
    private Result closed(Result result) {
        jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :id")
                .param("id", result.getId())
                .update();
        return result;
    }

    private void end(UUID version) {
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_version WHERE id = ?", version);
    }

    /** A review of the version with a listed or withheld practice, and no result. */
    private UUID pendingReview(BoardWork work, UUID version, String state, @Nullable String reason) {
        long developer = developer(work.scenario());
        UUID review = data.activeReview(work.scenario(), developer, ReviewStatus.QUEUED, Instant.now(), developer)
                .getId();
        submitted(review);
        jdbc.sql("UPDATE review SET item_version = :version WHERE id = :id")
                .param("version", version.toString())
                .param("id", review)
                .update();
        jdbc.sql("UPDATE review_item SET state = :state, reason = :reason WHERE review_id = :review")
                .param("state", state)
                .param("reason", reason)
                .param("review", review)
                .update();
        return review;
    }

    /** An ended trial of the version, with a report that quotes it and no job left to settle. */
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

    private UUID job(long workspaceId, UUID review, String processing) {
        UUID job = UUID.randomUUID();
        UUID run = RuntimeJobTestData.insertRun(jdbc, workspaceId, review, "FAILED", 0);
        jdbc.sql(
                        "INSERT INTO review_job(id, review_id, workspace_id, run_id, attempt, status, processing_status, trace_id,"
                                + " input, config_snapshot, submitted_at, completed_at, output, capture) VALUES (:id, :review,"
                                + " :ws, :run,(SELECT lease_epoch-1 FROM agent_run WHERE id=:run), 'FAILED', :processing, :trace, '{}'::jsonb, '{}'::jsonb, now(), now(),"
                                + " '{\"rawOutput\":\"a quote\"}'::jsonb, '{}'::jsonb)")
                .param("id", job)
                .param("run", run)
                .param("review", review)
                .param("ws", workspaceId)
                .param("processing", processing)
                .param("trace", job.toString().replace("-", ""))
                .update();
        return job;
    }

    private UUID cancelledJobWithCopy(UUID review, String processing) {
        UUID job = job(scm.workspace().getId(), review, processing);
        jdbc.sql("UPDATE review_job SET status = 'CANCELLED', output = NULL WHERE id = :id")
                .param("id", job)
                .update();
        keepCopy(job);
        return job;
    }

    /** The job's original composition inputs, with a file of the work that its review read. */
    private void keepCopy(UUID job) {
        jdbc.sql("INSERT INTO review_composition_basis(job_id, workspace_id, admission_attempt, basis_version,"
                        + " basis_digest, copy_id, expires_at, copies, tools, payload) VALUES (:job, :ws, 0, 2, :digest,"
                        + " :copy, now() + interval '1 day', '[]'::jsonb, '[]'::jsonb,"
                        + " '{\"files\":{\"board\":\"a quote\"}}'::jsonb)")
                .param("job", job)
                .param("ws", scm.workspace().getId())
                .param("digest", "b".repeat(64))
                .param("copy", UUID.randomUUID())
                .update();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("The latch stayed closed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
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

    private double runs(String outcome) {
        return registry.get(CoreMetrics.PRIVACY_JOB_COMPLETED)
                .tag("job", "board_result_cleanup")
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
