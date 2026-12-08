package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.core.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class EndedVersionResultSweeperIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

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
    private WebTestClient http;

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

    /** W5: the review stays, and with its results gone it reads unavailable, never as zero. */
    @Test
    void shouldLeaveAReviewThatReadsUnavailableAndNotZeroOnceItsResultsAreDeleted() {
        TeamWork board = teamWork(scm);
        UUID version = version(board, 1);
        Result result = closed(teamResult(board, version.toString()));
        end(version);

        sweeper.sweepNow();

        assertThat(rows("result", "id", result.getId())).isZero();
        // A reader of the team: anyone else reads the review as hidden before unavailable.
        http.get()
                .uri("/workspaces/" + scm.workspace().getWorkspaceSlug() + "/practices/reviews/" + result.getReviewId())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scm)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.contentState")
                .isEqualTo(ReviewContentState.UNAVAILABLE.name())
                .jsonPath("$.results")
                .isEmpty()
                .jsonPath("$.practices")
                .isEmpty()
                .jsonPath("$.coverage")
                .isEmpty();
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

    /** A version end clears the report of a trial that read it, which quotes the version; the trial's row stays. */
    @Test
    void shouldClearTheReportOfATrialOfAnEndedVersion() {
        TeamWork board = teamWork(scm);
        UUID ended = version(board, 1);
        UUID trial = trial(board, ended);
        UUID available = version(board, 2);
        UUID kept = trial(board, available);
        end(ended);

        sweeper.sweepNow();

        assertThat(rows("review", "report IS NULL AND origin = 'TRIAL' AND id", trial))
                .isOne();
        assertThat(rows("review", "report IS NOT NULL AND id", kept)).isOne();
    }

    /** A finished trial of the version, as a team trial is recorded: operational, with a report. */
    private UUID trial(TeamWork work, UUID version) {
        UUID trial = UUID.randomUUID();
        jdbc.sql("INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, status, ordered_at,"
                        + " created_at, completed_at, version_kind, audience, report) VALUES (:id, :ws, :item, 'ITEM',"
                        + " :version, 'TRIAL', 'COMPLETE', now(), now(), now(), 'SUBMITTED_VERSION', 'OPERATIONAL',"
                        + " CAST(:report AS jsonb))")
                .param("id", trial)
                .param("ws", work.scenario().workspace().getId())
                .param("item", work.scenario().item().getId())
                .param("version", version.toString())
                .param("report", "{\"schemaVersion\":1,\"candidates\":[]}")
                .update();
        return trial;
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
        jdbc.sql("INSERT INTO review_job(id, review_id, workspace_id, run_id, status, processing_status, trace_id,"
                        + " input, config_snapshot, submitted_at, completed_at, output, capture) VALUES (:id, :review,"
                        + " :ws, :run, 'FAILED', :processing, :trace, '{}'::jsonb, '{}'::jsonb, now(), now(),"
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

    private boolean reusable(UUID review, Result candidate, String version) {
        return results.findReuseCandidate(
                        candidate.getWorkspaceId(),
                        review,
                        candidate.getPracticeId(),
                        Objects.requireNonNull(candidate.getPracticeVersionId()),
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
