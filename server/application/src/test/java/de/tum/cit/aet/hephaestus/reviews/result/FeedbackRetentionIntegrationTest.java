package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.FeedbackRetentionProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Feedback and the results it cites are erased once the feedback retention has passed, and not a day before. */
class FeedbackRetentionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRetentionService retention;

    @Autowired
    private FeedbackRetentionProperties properties;

    @Autowired
    private FeedbackErasure erasure;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldEraseFeedbackAndItsResultsAt401DaysAndKeepThemAt399() {
        Scenario scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        // The database keeps microseconds and rounds, so a finer instant could read back later than its own end.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant cutoff = now.minus(properties.feedbackRetention());
        assertThat(properties.feedbackRetention()).isEqualTo(Duration.ofDays(400));

        // Delivered 399 days ago: the delivery counts, not the older creation, so both stay.
        UUID keptResult = result(scenario, days(now, 410));
        UUID deliveredRecently = feedback(scenario, keptResult, days(now, 410), days(now, 399));
        // Delivered 401 days ago.
        UUID erasedResult = result(scenario, days(now, 402));
        UUID deliveredLongAgo = feedback(scenario, erasedResult, days(now, 402), days(now, 401));
        // Never delivered: its creation counts.
        UUID undeliveredResult = result(scenario, days(now, 401));
        UUID undeliveredOld = feedback(scenario, undeliveredResult, days(now, 401), null);
        UUID youngResult = result(scenario, days(now, 399));
        UUID undeliveredYoung = feedback(scenario, youngResult, days(now, 399), null);
        // Expired, but its post started and never confirmed: it waits for the copy's cleanup receipt.
        UUID unresolvedResult = result(scenario, days(now, 402));
        UUID unresolved = feedback(scenario, unresolvedResult, days(now, 402), days(now, 401));
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'WRITE_STARTED',CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','UNKNOWN',
                       state,write_started_at FROM sample JOIN stored USING(id)
                """, UUID.randomUUID(), workspace, unresolved, Timestamp.from(days(now, 401)));
        // A running review reuses this one, so it stays until that review ends; a completed review's reuse does not.
        UUID readByRunning = result(scenario, days(now, 403));
        reuse(scenario, readByRunning, now, true);
        UUID readByCompleted = result(scenario, days(now, 403));
        reuse(scenario, readByCompleted, now, false);
        // No feedback cites these: their recording counts, whether a later result replaced them or not.
        UUID unreferencedYoung = result(scenario, days(now, 399));
        UUID unreferencedOld = current(scenario, days(now, 401));

        assertThat(erasure.workspacesWithExpired(cutoff)).contains(workspace);
        retention.purgeWorkspace(workspace, cutoff);

        assertThat(exists("feedback", deliveredRecently)).isTrue();
        assertThat(exists("result", keptResult)).isTrue();
        assertThat(exists("feedback", undeliveredYoung)).isTrue();
        assertThat(exists("result", youngResult)).isTrue();
        assertThat(exists("result", unreferencedYoung)).isTrue();
        assertThat(exists("result", readByRunning)).isTrue();
        assertThat(exists("result", readByCompleted)).isFalse();
        assertThat(exists("feedback", unresolved)).isTrue();
        assertThat(exists("result", unresolvedResult)).isTrue();

        assertThat(exists("feedback", deliveredLongAgo)).isFalse();
        assertThat(exists("result", erasedResult)).isFalse();
        assertThat(exists("feedback", undeliveredOld)).isFalse();
        assertThat(exists("result", undeliveredResult)).isFalse();
        assertThat(exists("result", unreferencedOld)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM text_source WHERE workspace_id = ? AND feedback_id IN (?, ?)",
                        Long.class,
                        workspace,
                        deliveredLongAgo,
                        undeliveredOld))
                .isZero();
    }

    /**
     * ADR 0184 rule 2: the versions of an edited feedback go together once the newest passed the retention. A feedback
     * that replaced one of them without editing it has its own retention.
     */
    @Test
    void shouldKeepEveryRevisionOfALineageUntilItsNewestExpires() {
        Scenario scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID result = result(scenario, days(now, 10));
        UUID original = feedback(scenario, result, days(now, 9), days(now, 9));
        UUID middle = edit(feedback(scenario, result, days(now, 8), days(now, 8)), original);
        UUID newest = edit(feedback(scenario, result, days(now, 4), days(now, 4)), middle);
        UUID unsent = edit(feedback(scenario, result, days(now, 7), null), original);
        UUID replacement = feedback(scenario, result, days(now, 1), days(now, 1));
        jdbc.update("UPDATE feedback SET replaces_id=? WHERE id=?", middle, replacement);

        retention.purgeWorkspace(workspace, days(now, 5));
        assertThat(List.of(original, middle, newest, unsent, replacement))
                .allSatisfy(id -> assertThat(exists("feedback", id)).isTrue());

        retention.purgeWorkspace(workspace, days(now, 3));
        assertThat(List.of(original, middle, newest, unsent))
                .allSatisfy(id -> assertThat(exists("feedback", id)).isFalse());
        assertThat(exists("feedback", replacement)).isTrue();
        assertThat(exists("result", result)).isTrue();
    }

    /** ADR 0184 rule 4: one revision that Hephaestus still writes holds the whole lineage, and no other one. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepALineageWhileOneRevisionStillHasAWrite(boolean thread) {
        Scenario scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID result = result(scenario, days(now, 10));
        UUID original = feedback(scenario, result, days(now, 9), days(now, 9));
        UUID edit = edit(feedback(scenario, result, days(now, 8), days(now, 8)), original);
        UUID other = feedback(scenario, result, days(now, 8), days(now, 8));
        UUID copy = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,?,CAST(? AS timestamptz),CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,write_started_at,posted_at FROM sample JOIN stored USING(id)
                """,
                        copy,
                        workspace,
                        original,
                        thread ? "POSTED" : "WRITE_STARTED",
                        Timestamp.from(days(now, 9)),
                        thread ? Timestamp.from(days(now, 9)) : null);
        if (thread) resolution(scenario, UUID.randomUUID(), copy, "PENDING");

        retention.purgeWorkspace(workspace, days(now, 5));

        assertThat(exists("feedback", original)).isTrue();
        assertThat(exists("feedback", edit)).isTrue();
        assertThat(exists("feedback", other)).isFalse();

        jdbc.update("DELETE FROM feedback_copy WHERE id=?", copy);
        retention.purgeWorkspace(workspace, days(now, 5));
        assertThat(exists("feedback", original)).isFalse();
        assertThat(exists("feedback", edit)).isFalse();
    }

    /**
     * ADR 0184 rule 3: an edit that commits while retention waits for the original's lock keeps the lineage. The edit
     * shares the original's key, so retention sees it once it holds the lock.
     */
    @Test
    void shouldKeepALineageThatGetsAnEditWhileRetentionWaits() throws Exception {
        Scenario scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID result = result(scenario, days(now, 10));
        UUID original = feedback(scenario, result, days(now, 9), days(now, 9));
        var holder = new AtomicInteger();
        var edited = new AtomicReference<UUID>();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var editing = threads.submit(() -> transactions.executeWithoutResult(status -> {
                holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                edited.set(edit(feedback(scenario, result, now, now), original));
                held.countDown();
                awaitRelease(release);
            }));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            var purging = threads.submit(() -> retention.purgeWorkspace(workspace, days(now, 5)));
            try {
                awaitWaiter(holder.get());
            } finally {
                release.countDown();
            }
            editing.get(30, TimeUnit.SECONDS);
            purging.get(30, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForObject(
                        "SELECT replaces_id FROM feedback WHERE id=?",
                        UUID.class,
                        Objects.requireNonNull(edited.get())))
                .isEqualTo(original);
    }

    /**
     * ADR 0184 rule 4: a thread change that has not committed yet when retention runs keeps the lineage, and retention
     * does not wait for it. The first resolve of a thread adds its row, a later reopen changes that row.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepALineageWhoseThreadChangesWhileRetentionRuns(boolean reopen) {
        Scenario scenario = data.scenario();
        long workspace = scenario.workspace().getId();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID result = result(scenario, days(now, 10));
        UUID original = feedback(scenario, result, days(now, 9), days(now, 9));
        UUID edit = edit(feedback(scenario, result, days(now, 8), days(now, 8)), original);
        UUID other = feedback(scenario, result, days(now, 8), days(now, 8));
        UUID copy = UUID.randomUUID();
        UUID thread = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'POSTED',CAST(? AS timestamptz),CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,posted_at FROM sample JOIN stored USING(id)
                """, copy, workspace, original, Timestamp.from(days(now, 9)), Timestamp.from(days(now, 9)));
        if (reopen) resolution(scenario, thread, copy, "DONE");

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.executeWithoutResult(status -> {
                if (reopen) jdbc.update("""
                            WITH held AS (
                              SELECT id, workspace_id FROM feedback_thread_resolution
                              WHERE workspace_id=? AND id=? FOR UPDATE)
                            UPDATE thread_message m SET wanted=false,seen=NULL,generation=2
                            FROM held WHERE m.workspace_id=held.workspace_id AND m.id=held.id
                            """, workspace, thread);
                else resolution(scenario, thread, copy, "PENDING");
                assertThat(threads.submit(() -> retention.purgeWorkspace(workspace, days(now, 5))))
                        .as("retention ends while the thread change is still open")
                        .succeedsWithin(Duration.ofSeconds(30));
            });
        }
        // No lock protects the lineage any more, only the change that still waits for its answer.
        retention.purgeWorkspace(workspace, days(now, 5));

        assertThat(exists("feedback", original)).isTrue();
        assertThat(exists("feedback", edit)).isTrue();
        assertThat(exists("feedback_thread_resolution", thread)).isTrue();
        assertThat(exists("feedback", other)).isFalse();

        jdbc.update("UPDATE thread_message SET seen=wanted WHERE workspace_id=? AND id=?", workspace, thread);
        retention.purgeWorkspace(workspace, days(now, 5));
        assertThat(exists("feedback", original)).isFalse();
        assertThat(exists("feedback", edit)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM thread_message WHERE workspace_id=? AND id=?",
                        Long.class,
                        workspace,
                        thread))
                .isZero();
    }

    private void resolution(Scenario scenario, UUID id, UUID copy, String state) {
        jdbc.update("""
                WITH decision AS (
                  INSERT INTO feedback_thread_resolution(id,workspace_id,item_id,thread_ref,copy_id,changed_at)
                  VALUES(?,?,?,'thread',?,now()) RETURNING workspace_id,id)
                INSERT INTO thread_message(workspace_id,id,generation,wanted,seen,resolve_written)
                SELECT workspace_id,id,1,true,CASE WHEN ?='DONE' THEN true END,false FROM decision
                """, id, scenario.workspace().getId(), scenario.item().getId(), copy, state);
    }

    private void awaitWaiter(int holder) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    holder))) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("retention did not wait for the edit");
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            if (!release.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("release latch timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Makes the feedback a quiet edit of {@code of}: both name the same work and the same provider comment. */
    private UUID edit(UUID id, UUID of) {
        jdbc.update("UPDATE feedback SET destination='ON_WORK' WHERE id IN (?,?)", id, of);
        jdbc.update(
                "UPDATE feedback SET replaces_id=?,composition=jsonb_build_object('editOf',CAST(? AS text)) WHERE id=?",
                of,
                of.toString(),
                id);
        return id;
    }

    private static Instant days(Instant now, int days) {
        return now.minus(Duration.ofDays(days));
    }

    /** A result that a later one replaced, as all but the current result of a practice, item and developer are. */
    private UUID result(Scenario scenario, Instant recordedAt) {
        var result = data.result(scenario, ResultOutcome.NOT_MET, recordedAt, recordedAt);
        data.end(result, recordedAt);
        return result.getId();
    }

    private UUID current(Scenario scenario, Instant recordedAt) {
        return data.result(scenario, ResultOutcome.NOT_MET, recordedAt, recordedAt)
                .getId();
    }

    private UUID feedback(Scenario scenario, UUID resultId, Instant createdAt, @Nullable Instant deliveredAt) {
        UUID id = UUID.randomUUID();
        var result =
                jdbc.queryForMap("SELECT review_id, item_id, person_account_id FROM result WHERE id = ?", resultId);
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,"
                        + "delivered_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE',?,'Explain the purpose.',?,?)",
                id,
                scenario.workspace().getId(),
                result.get("review_id"),
                result.get("item_id"),
                result.get("item_id"),
                scenario.workspace().getId(),
                result.get("person_account_id"),
                deliveredAt == null ? "READY" : "DELIVERED",
                Timestamp.from(createdAt),
                deliveredAt == null ? null : Timestamp.from(deliveredAt));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                id,
                resultId,
                result.get("person_account_id"));
        return id;
    }

    /** A newer review of the same item that reused {@code resultId}, still running or completed. */
    private void reuse(Scenario scenario, UUID resultId, Instant now, boolean running) {
        var review = data.result(
                scenario, ResultOutcome.NOT_MET, now, running ? ReviewStatus.RUNNING : ReviewStatus.COMPLETE);
        data.end(review, now);
        jdbc.update(
                "UPDATE review_item SET state='REUSED',result_id=? WHERE review_id=? AND workspace_id=?",
                resultId,
                review.getReviewId(),
                scenario.workspace().getId());
    }

    private boolean exists(String table, UUID id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM " + table + " WHERE id = ?)", Boolean.class, id));
    }
}
