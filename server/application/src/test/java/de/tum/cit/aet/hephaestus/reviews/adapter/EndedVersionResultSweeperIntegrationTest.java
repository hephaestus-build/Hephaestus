package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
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
    private ReviewSummaryQueryService summaries;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TeamStorageData submitted;

    @Autowired
    private TransactionTemplate transactions;

    private Scenario scm;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario(DefinitionTestFixtures.definition());
    }

    @AfterEach
    void clearTheReader() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldDeleteTheResultsOfEndedVersionsAndKeepEveryOtherResult() {
        TeamWork board = teamWork(scm);
        UUID withdrawn = version(board, 1);
        Result ofWithdrawn = closed(teamResult(board, withdrawn.toString()));
        UUID expired = version(board, 2);
        Result ofExpired = closed(teamResult(board, expired.toString()));
        Result ofAvailable = teamResult(board, version(board, 3).toString());
        TeamWork removed = teamWork(scm);
        Result ofRemovedItem = teamResult(removed, version(removed, 1).toString());
        Scenario elsewhere = data.inAnotherWorkspace(scm);
        TeamWork theirs = teamWork(elsewhere);
        Result theirResult = teamResult(theirs, version(theirs, 1).toString());
        Result ofWork = data.result(scm, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)));
        end(withdrawn);
        jdbc.sql("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = :id")
                .param("id", expired)
                .update();
        jdbc.sql("UPDATE team_item SET removed_at = now() WHERE id = :id")
                .param("id", removed.teamItem())
                .update();
        double successes = runs("success");

        sweeper.sweepNow();

        for (Result gone : new Result[] {ofWithdrawn, ofExpired, ofRemovedItem}) {
            assertThat(rows("result", "id", gone.getId())).isZero();
            assertThat(rows("problem", "result_id", gone.getId())).isZero();
            assertThat(rows("review_item", "result_id", gone.getId())).isZero();
            assertThat(rows("review", "id", gone.getReviewId())).isOne();
        }
        for (Result kept : new Result[] {ofAvailable, theirResult, ofWork}) {
            assertThat(rows("result", "id", kept.getId())).isOne();
            assertThat(rows("review_item", "result_id", kept.getId())).isOne();
        }
        assertThat(runs("success")).isEqualTo(successes + 1);

        sweeper.sweepNow();

        assertThat(rows("result", "id", ofAvailable.getId())).isOne();
        assertThat(runs("success")).isEqualTo(successes + 2);
    }

    /** A captured version is deleted at its end. The observations of its private review go with the next run. */
    @Test
    void shouldDeleteTheResultsOfACapturedVersionOnceItsTimeHasEnded() {
        var rows = new PrivateReviewRows(jdbcTemplate, transactions, submitted);
        long developer = developer(scm);
        var ended = rows.review(scm, developer, "An ended board", hourAgo());
        var kept = rows.review(data.onOtherWork(scm), developer, "A board that stays", hourAgo());
        rows.expire(ended.versionId());

        sweeper.sweepNow();

        assertThat(rows("result", "id", ended.resultId())).isZero();
        assertThat(rows("problem", "result_id", ended.resultId())).isZero();
        assertThat(rows("review", "id", ended.reviewId())).isOne();
        assertThat(rows("result", "id", kept.resultId())).isOne();

        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM captured_work WHERE id = ?", kept.workId());
        sweeper.sweepNow();

        assertThat(rows("result", "id", kept.resultId()))
                .as("the result of a version that is gone")
                .isZero();
    }

    /**
     * W5: the review stays, and with its results gone it reads unavailable, never as zero. Only a member of the team
     * reads a team review's content state (ADR 0167), so the team's member reads it.
     */
    @Test
    void shouldLeaveAReviewThatReadsUnavailableAndNotZeroOnceItsResultsAreDeleted() {
        TeamWork board = teamWork(scm);
        UUID version = version(board, 1);
        Result result = closed(teamResult(board, version.toString()));
        end(version);

        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isZero();
        new TeamReviewRows(jdbc).teamMentoring(scm.workspace().getId(), true);
        long reader = developer(scm);
        asAccount(reader);
        var review = summaries.detailForRequester(result.getWorkspaceId(), result.getReviewId(), reader);
        assertThat(review.contentState()).isEqualTo(ReviewContentState.UNAVAILABLE);
        assertThat(review.results()).isNull();
        assertThat(review.practices()).isEmpty();
        assertThat(review.coverage()).isEmpty();
    }

    @Test
    void shouldKeepTheResultsAndSayThatWorkRemainsWhereItCannotBeSure() {
        TeamWork unknownVersion = teamWork(scm);
        Result namesNoVersion = teamResult(unknownVersion, UUID.randomUUID().toString());
        TeamWork badId = teamWork(scm);
        Result namesNoId = teamResult(badId, "version-1");
        TeamWork shortened = teamWork(scm);
        UUID ended = version(shortened, 1, UUID.fromString("01234567-89ab-4cde-8f01-234567890abc"));
        // Java reads this shortened text as that ID. It names no version.
        Result namesPartOfAnId = teamResult(shortened, "1234567-89ab-4cde-8f01-234567890abc");
        end(ended);
        double incomplete = runs("incomplete");

        sweeper.sweepNow();

        for (Result kept : new Result[] {namesNoVersion, namesNoId, namesPartOfAnId})
            assertThat(rows("result", "id", kept.getId())).isOne();
        assertThat(runs("incomplete")).isEqualTo(incomplete + 1);
    }

    @Test
    void shouldKeepAndReportATeamReviewThatDoesNotSayItReadsASubmittedVersion() {
        TeamWork board = teamWork(scm);
        UUID version = version(board, 1);
        Result result = data.result(board.scenario(), ResultOutcome.NOT_MET, hourAgo(), hourAgo(), version.toString());
        // A writer defect: a team review of a team item that names the revision of an item.
        marked(result.getReviewId(), board.team(), "ITEM_REVISION");
        end(version);
        double incomplete = runs("incomplete");

        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isOne();
        assertThat(runs("incomplete")).isEqualTo(incomplete + 1);
    }

    @Test
    void shouldClearWhatCanStillQuoteAnEndedVersionAndKeepTheRest() {
        TeamWork board = teamWork(scm);
        UUID ended = version(board, 1);
        UUID staged = stagedReview(board, ended, "STAGED", null);
        UUID refused = stagedReview(board, ended, "WITHHELD", "ROLE_UNAVAILABLE");
        UUID settled = job(scm.workspace().getId(), staged, "DONE");
        UUID available = version(board, 2);
        UUID ofAvailable = stagedReview(board, available, "STAGED", null);
        UUID kept = job(scm.workspace().getId(), ofAvailable, "DONE");
        end(ended);
        double successes = runs("success");

        sweeper.sweepNow();

        assertThat(reducedTo(staged, "WITHHELD", "VERSION_UNAVAILABLE")).isTrue();
        assertThat(reducedTo(refused, "WITHHELD", "ROLE_UNAVAILABLE")).isTrue();
        assertThat(rows("review_job", "output IS NULL AND capture IS NOT NULL AND id", settled))
                .isOne();
        assertThat(rows(
                        "review_item",
                        "state = 'STAGED' AND staged_payload->'candidate'->>'summary' IS NOT NULL AND review_id",
                        ofAvailable))
                .isOne();
        assertThat(rows("review_job", "output IS NOT NULL AND id", kept)).isOne();
        assertThat(runs("success")).isEqualTo(successes + 1);
    }

    /** A cancelled job stores no output, so the copy of the work that it kept is all that still quotes the version. */
    @Test
    void shouldDeleteTheCopyThatACancelledJobKeptOfAnEndedVersion() {
        TeamWork board = teamWork(scm);
        UUID ended = version(board, 1);
        UUID cancelled = cancelledJobWithCopy(stagedReview(board, ended, "WITHHELD", "VERSION_UNAVAILABLE"), "DONE");
        UUID unsettled = cancelledJobWithCopy(stagedReview(board, ended, "WITHHELD", "VERSION_UNAVAILABLE"), "PENDING");
        UUID ofAvailable = cancelledJobWithCopy(stagedReview(board, version(board, 2), "STAGED", null), "DONE");
        end(ended);

        // The first run also clears the staged content. The next ones find a review that holds only the copy.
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

    /** A job without an output can still store why it ended, or how its measurement ended. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "outcome = 'AUTHORITY_CHANGED'",
                "measured_status = 'TIMED_OUT', measured_error = 'The container timed out.'"
            })
    void shouldClearTheOutcomeAndTheMeasurementOfAnEndedVersionWithoutAnOutput(String stored) {
        TeamWork board = teamWork(scm);
        UUID ended = version(board, 1);
        UUID settled =
                job(scm.workspace().getId(), stagedReview(board, ended, "WITHHELD", "VERSION_UNAVAILABLE"), "DONE");
        UUID kept = job(scm.workspace().getId(), stagedReview(board, version(board, 2), "STAGED", null), "DONE");
        end(ended);
        // The first run also clears the staged content. The next one finds a review that holds only these columns.
        sweeper.sweepNow();
        for (UUID job : List.of(settled, kept))
            jdbc.sql("UPDATE review_job SET output = NULL, " + stored + " WHERE id = :id")
                    .param("id", job)
                    .update();

        sweeper.sweepNow();

        String held = "num_nonnulls(output, outcome, measured_status, measured_error) > 0 AND id";
        assertThat(rows("review_job", held, settled)).isZero();
        assertThat(rows("review_job", held, kept))
                .as("the version is still available")
                .isOne();
    }

    /** A trial keeps what it found in its report, which can quote the version that it read (ADR 0118). */
    @Test
    void shouldClearTheReportOfATrialOfAnEndedVersionAndKeepATrialOfAnAvailableOne() {
        TeamWork board = teamWork(scm);
        UUID ended = version(board, 1);
        UUID ofEnded = trial(board, ended);
        UUID ofAvailable = trial(board, version(board, 2));
        end(ended);

        sweeper.sweepNow();

        assertThat(rows("review", "report IS NULL AND id", ofEnded)).isOne();
        assertThat(rows("review", "report->'candidates'->0->>'summary' = 'a quote' AND id", ofAvailable))
                .isOne();
    }

    @Test
    void shouldWaitForAReviewJobToSettleBeforeItDeletes() {
        TeamWork board = teamWork(scm);
        UUID version = version(board, 1);
        Result result = teamResult(board, version.toString());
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

    @Test
    void shouldKeepAResultThatAReuseTookWhileTheRunDeletes() throws Exception {
        TeamWork board = teamWork(scm);
        UUID version = version(board, 1);
        Result result = teamResult(board, version.toString());
        var reuser =
                data.activeReview(board.scenario(), developer(scm), ReviewStatus.QUEUED, Instant.now(), developer(scm));
        // Only a review of the same team may name the team's result (review_item_team).
        submitted(reuser.getId(), board.team());
        end(version);
        double incomplete = runs("incomplete");
        var reused = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var capture = executor.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.sql("UPDATE review_item SET state = 'REUSED', result_id = :result WHERE review_id = :review")
                        .param("result", result.getId())
                        .param("review", reuser.getId())
                        .update();
                reused.countDown();
                await(commit);
            }));
            try {
                assertThat(reused.await(10, TimeUnit.SECONDS)).isTrue();
                var sweep = executor.submit(sweeper::sweepNow);
                // The run cannot see the reuse yet, and its result lock waits for it.
                assertThatThrownBy(() -> sweep.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                capture.get(10, TimeUnit.SECONDS);
                sweep.get(30, TimeUnit.SECONDS);
            } finally {
                commit.countDown();
            }
        }

        assertThat(rows("result", "id", result.getId())).isOne();
        assertThat(rows("review_item", "review_id", reuser.getId())).isOne();
        assertThat(runs("incomplete")).isEqualTo(incomplete + 1);
    }

    @Test
    void shouldNeverReuseAResultAcrossSubmittedVersions() {
        TeamWork board = teamWork(scm);
        UUID first = version(board, 1);
        Result ofFirst = teamResult(board, first.toString());
        var next =
                data.activeReview(board.scenario(), developer(scm), ReviewStatus.QUEUED, Instant.now(), developer(scm));
        submitted(next.getId(), board.team());
        Result ofWork = data.result(scm, ResultOutcome.NOT_MET, hourAgo());
        var laterWork = data.activeReview(scm, developer(scm), ReviewStatus.QUEUED, Instant.now(), developer(scm));

        assertThat(reusable(next.getId(), ofFirst, UUID.randomUUID().toString()))
                .as("another version of the team item")
                .isFalse();
        assertThat(reusable(next.getId(), ofFirst, first.toString()))
                .as("the same version")
                .isTrue();
        assertThat(reusable(laterWork.getId(), ofWork, Objects.requireNonNull(laterWork.getItemVersion())))
                .as("another version of other work stays reusable")
                .isTrue();
    }

    private record TeamWork(Scenario scenario, UUID team, long teamItem) {}

    /** A team project with one item, and the item row that its reviews key on. */
    private TeamWork teamWork(Scenario s) {
        long ws = s.workspace().getId();
        UUID team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, :name, now())")
                .param("id", team)
                .param("ws", ws)
                .param("name", team.toString())
                .update();
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), :ws, :team, :account, now())")
                .param("ws", ws)
                .param("team", team)
                .param("account", developer(s))
                .update();
        long teamItem = jdbc.sql("INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (:ws, :team, 'team.board', now()) RETURNING id")
                .param("ws", ws)
                .param("team", team)
                .query(Long.class)
                .single();
        var item = new Item();
        item.setWorkspaceId(ws);
        item.setKind(new ItemKind("team.board"));
        item.setSourceId(teamItem);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        return new TeamWork(new Scenario(s.workspace(), s.account(), s.practice(), item), team, teamItem);
    }

    private UUID version(TeamWork work, int number) {
        return version(work, number, UUID.randomUUID());
    }

    private UUID version(TeamWork work, int number, UUID version) {
        jdbc.sql("INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (:id, :ws, :item, :number, :account,"
                        + " now() - interval '1 day', gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')")
                .param("id", version)
                .param("ws", work.scenario().workspace().getId())
                .param("item", work.teamItem())
                .param("number", number)
                .param("account", developer(work.scenario()))
                .update();
        return version;
    }

    private Result teamResult(TeamWork work, String version) {
        Result result = data.result(work.scenario(), ResultOutcome.NOT_MET, hourAgo(), hourAgo(), version);
        submitted(result.getReviewId(), work.team());
        return result;
    }

    private void submitted(UUID review, UUID team) {
        marked(review, team, "SUBMITTED_VERSION");
    }

    private void marked(UUID review, UUID team, String versionKind) {
        new TeamReviewRows(jdbc).audience(review, versionKind, ReviewAudience.TEAM, team);
    }

    /** One open result per practice and item: end an earlier one before the next version's result. */
    private Result closed(Result result) {
        jdbc.sql("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = :id")
                .param("id", result.getId())
                .update();
        return result;
    }

    private void end(UUID version) {
        jdbc.sql("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = :id")
                .param("id", version)
                .update();
    }

    /** A review of the version with a staged candidate and copied evidence, and no result. */
    private UUID stagedReview(TeamWork work, UUID version, String state, @Nullable String reason) {
        long developer = developer(work.scenario());
        UUID review = data.activeReview(work.scenario(), developer, ReviewStatus.QUEUED, Instant.now(), developer)
                .getId();
        submitted(review, work.team());
        jdbc.sql("UPDATE review SET item_version = :version WHERE id = :id")
                .param("version", version.toString())
                .param("id", review)
                .update();
        jdbc.sql("UPDATE review_item SET state = :state, reason = :reason, staged_attempt = 0,"
                        + " staged_payload = jsonb_build_object('digest', 'd',"
                        + " 'candidate', jsonb_build_object('summary', 'a quote'),"
                        + " 'evidence', jsonb_build_object('file', 'a copy'), 'reason', CAST(:reason AS text))"
                        + " WHERE review_id = :review")
                .param("state", state)
                .param("reason", reason)
                .param("review", review)
                .update();
        return review;
    }

    /** An ended trial of the version, with a report that quotes it and no job left to settle. */
    private UUID trial(TeamWork work, UUID version) {
        var trial = admissions.pending(work.scenario(), Instant.now(), null, version.toString(), ReviewOrigin.TRIAL);
        admissions.removeRuntime(trial);
        UUID review = trial.review().getId();
        submitted(review, work.team());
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

    private boolean reducedTo(UUID review, String state, String reason) {
        return jdbc.sql("SELECT state = :state AND reason = :reason AND staged_payload = jsonb_build_object("
                        + "'digest', 'd', 'candidate', NULL, 'evidence', '{}'::jsonb, 'reason', CAST(:reason AS text))"
                        + " FROM review_item WHERE review_id = :review")
                .param("state", state)
                .param("reason", reason)
                .param("review", review)
                .query(Boolean.class)
                .single();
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

    private boolean reusable(UUID review, Result candidate, String version) {
        return results.findReuseCandidate(
                        candidate.getWorkspaceId(),
                        review,
                        candidate.getPracticeId(),
                        List.of(Objects.requireNonNull(candidate.getPracticeVersionId())),
                        candidate.getItemId(),
                        version,
                        candidate.getDeveloperId())
                .isPresent();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("The latch stayed closed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void asAccount(long account) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(account))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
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
                .tag("job", "team_result_cleanup")
                .tag("outcome", outcome)
                .counter()
                .count();
    }
}
