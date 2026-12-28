package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.reviews.review.DefaultAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessDecision;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceReadinessCheck;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

public final class RuntimeJobTestData {
    /** How long a fixture's lease lasts unless the test sets another. */
    public static final Duration LEASE = Duration.ofMinutes(10);

    private RuntimeJobTestData() {}

    /** A job whose composition run is at its first claim. */
    public static UUID composition(JdbcTemplate jdbc, long workspaceId, UUID review) {
        var job = UUID.randomUUID();
        jdbc.update("""
                WITH run AS (
                  INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                      leased_until, available_at, created_at, started_at)
                  VALUES (gen_random_uuid(), ?, 'REVIEW_COMPOSE', 'BATCH', ?, 'LEASED', 0, 1,
                      now() + interval '10 minutes', now(), now(), now())
                  RETURNING id)
                INSERT INTO review_job(id, review_id, workspace_id, run_id, attempt, submitted_at, status, started_at, trace_id,
                    input, config_snapshot)
                SELECT ?, q.id, q.workspace_id, run.id, 0, now(), 'RUNNING', now(), 'trace',
                       jsonb_build_object('itemId',q.item_id,'assignments',jsonb_build_array()), '{}'
                  FROM run CROSS JOIN review q WHERE q.id=? AND q.workspace_id=?
                """, workspaceId, "review:" + review, job, review, workspaceId);
        return job;
    }

    /** A capture's readiness report in which one practice runs, as every attempt that starts its sandbox has one. */
    public static AutomatedReviewReadinessReport readyReport(String itemKind, Instant decidedAt) {
        return readyReport(itemKind, decidedAt, "test-practice");
    }

    static AutomatedReviewReadinessReport readyReport(String itemKind, Instant decidedAt, String practiceSlug) {
        var contract = new SourceContractVersion("3.2.0");
        var check = new SourceReadinessCheck(
                new SourceKind("scm.pull-request.core"), contract, decidedAt, decidedAt, true, List.of());
        return new AutomatedReviewReadinessReport(
                contract,
                "a".repeat(64),
                itemKind,
                decidedAt,
                decidedAt,
                List.of(new AutomatedReviewReadinessDecision(practiceSlug, decidedAt, true, List.of(), List.of(check))),
                Map.of());
    }

    public static void initialize(ReviewJob job, long workspaceId) {
        if (job.getId() == null) job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspaceId);
        if (job.getReviewId() == null) job.setReviewId(UUID.randomUUID());
        if (job.getRunId() == null) job.setRunId(UUID.randomUUID());
        if (job.getInput() == null)
            job.setInput(new ReviewJobInput(1, List.of(new ReviewAssignmentId(job.getReviewId(), 1, 1))));
    }

    /** The call fields that a sandbox request reads of the job ({@link ReviewJobRepository#findCall}). */
    public static ReviewJobRepository.ReviewJobCall call(ReviewJob job) {
        return new ReviewJobRepository.ReviewJobCall(
                job.getId(),
                job.getWorkspaceId(),
                job.getReviewId(),
                Objects.requireNonNull(job.getRunId()),
                job.getStatus(),
                job.getAttempt(),
                job.getExecutionStartedAt(),
                job.getConfigSnapshot(),
                job.getInput(),
                job.getAdmissionAttempt(),
                job.getAdmissionDigest());
    }

    /** Sets the number of the last claim that took the job, as its claim writes it; -1 before the first. */
    public static ReviewJob attempt(ReviewJob job, int attempt) {
        ReflectionTestUtils.setField(job, "attempt", attempt);
        return job;
    }

    /** What the job's leased run says when {@code spent} attempts spent a retry; for tests without a database. */
    public static AgentRunFacts facts(ReviewJob job, int spent) {
        var now = Instant.now();
        return new AgentRunFacts(
                job.getRunId(),
                AgentRunKind.REVIEW,
                AgentRunBand.BATCH,
                ReviewRunKind.subject(job.getReviewId()),
                AgentRunState.LEASED,
                ReviewRunKind.epoch(job.getAttempt()),
                spent,
                now,
                null,
                null,
                now,
                now);
    }

    /** The attempts of the job's run that spent a retry, as its row says now. */
    public static int spent(JdbcTemplate jdbc, ReviewJob job) {
        Integer spent = jdbc.queryForObject("SELECT attempt FROM agent_run WHERE id=?", Integer.class, job.getRunId());
        return Objects.requireNonNull(spent);
    }

    /** The number that the next claim of a queued job gives it, which is what people see of a review that waits. */
    public static int nextAttempt(JdbcTemplate jdbc, ReviewJob job) {
        return ReviewRunKind.attempt(fence(jdbc, job).epoch() + 1);
    }

    /** The jobs of the review, in the order in which a claim was offered their runs. */
    public static List<UUID> jobsOf(JdbcTemplate jdbc, long workspaceId, UUID reviewId) {
        return jdbc.query(
                "SELECT j.id FROM review_job j JOIN agent_run r ON r.id = j.run_id"
                        + " WHERE j.workspace_id=? AND j.review_id=? ORDER BY r.available_at, j.id",
                (rs, row) -> rs.getObject(1, UUID.class),
                workspaceId,
                reviewId);
    }

    /** From when the job's run is offered to a claim, as its row says now. */
    public static Instant availableAt(JdbcTemplate jdbc, ReviewJob job) {
        Timestamp available =
                jdbc.queryForObject("SELECT available_at FROM agent_run WHERE id=?", Timestamp.class, job.getRunId());
        return Objects.requireNonNull(available).toInstant();
    }

    /** What the job's queued run waits for, as its row says now. */
    public static @Nullable String hold(JdbcTemplate jdbc, ReviewJob job) {
        return jdbc.queryForObject("SELECT hold_reason FROM agent_run WHERE id=?", String.class, job.getRunId());
    }

    /** The fence of the claim that the job's run holds now. */
    public static AgentRunFence fence(JdbcTemplate jdbc, ReviewJob job) {
        Integer epoch =
                jdbc.queryForObject("SELECT lease_epoch FROM agent_run WHERE id=?", Integer.class, job.getRunId());
        return new AgentRunFence(job.getRunId(), job.getWorkspaceId(), Objects.requireNonNull(epoch));
    }

    /**
     * Inserts the job's review if it is missing, and the job's run in the state its status needs: a queued run for a
     * queued job, a run leased under the job's attempt for a running one, an ended run otherwise. Call it before
     * the job is saved; the database refuses a job and a run that disagree when the transaction commits. It turns
     * practices on in the workspace, because a review runs only while they are.
     */
    public static ReviewJob persistParent(JdbcTemplate jdbc, ReviewJob job) {
        return persistParent(jdbc, job, ReviewKind.ITEM);
    }

    /**
     * As {@link #persistParent(JdbcTemplate, ReviewJob)}, with a review of {@code kind}. A review keeps the kind of
     * version and the audience it was created with, so a scan is created as one, with the budget that a scan needs.
     */
    public static ReviewJob persistParent(JdbcTemplate jdbc, ReviewJob job, ReviewKind kind) {
        return persistParent(jdbc, job, kind, 0);
    }

    /** As {@link #persistParent(JdbcTemplate, ReviewJob)}, for a job whose run has spent {@code spent} retries. */
    public static ReviewJob persistParent(JdbcTemplate jdbc, ReviewJob job, int spent) {
        return persistParent(jdbc, job, ReviewKind.ITEM, spent);
    }

    private static ReviewJob persistParent(JdbcTemplate jdbc, ReviewJob job, ReviewKind kind, int spent) {
        Boolean present = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM review WHERE id=? AND workspace_id=?)",
                Boolean.class,
                job.getReviewId(),
                job.getWorkspaceId());
        if (!Boolean.TRUE.equals(present)) {
            long itemId = insertReview(jdbc, job, kind, "test.item");
            job.setInput(new ReviewJobInput(itemId, List.of(new ReviewAssignmentId(job.getReviewId(), 1, itemId))));
        }
        return persistRun(jdbc, job, spent);
    }

    /**
     * As {@link #persistParent(JdbcTemplate, ReviewJob)}, for a new review whose assignments the job can load: one for
     * each of {@code practices}, about nobody. Every recheck of a review reads them, so a review with the assignment that
     * {@link #persistParent(JdbcTemplate, ReviewJob)} only names ends at its first one.
     *
     * @param practices practices about no role, all on pull requests
     */
    public static ReviewJob persistParent(JdbcTemplate jdbc, ReviewJob job, List<Practice> practices) {
        // A kind whose people an owner names: work that nobody can attribute is reviewed by no model.
        long itemId = insertReview(jdbc, job, ReviewKind.ITEM, "scm.pull_request");
        var mapper = new JsonMapper();
        var slots = List.of(new BoundModelSlot(
                "review",
                ModelKind.CHAT,
                new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of())));
        String digest = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_model_digest(CAST(? AS jsonb))", String.class, mapper.writeValueAsString(slots)));
        for (var practice : practices) {
            jdbc.update(
                    "INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,method)"
                            + " VALUES (?,?,?,?,'READY','ITEM',CAST(? AS jsonb))",
                    job.getReviewId(),
                    job.getWorkspaceId(),
                    practice.getId(),
                    practice.getCurrentVersion().getId(),
                    mapper.writeValueAsString(new ReviewMethod(1, digest, slots)));
            jdbc.update(
                    "INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_path,item_version,detail)"
                            + " SELECT ?,workspace_id,?,id,kind,path,'test:1','{\"developerId\":null}' FROM item"
                            + " WHERE id=? AND workspace_id=?",
                    job.getReviewId(),
                    practice.getId(),
                    itemId,
                    job.getWorkspaceId());
        }
        job.setInput(new ReviewJobInput(
                itemId,
                practices.stream()
                        .map(practice -> new ReviewAssignmentId(job.getReviewId(), practice.getId(), itemId))
                        .toList()));
        return persistRun(jdbc, job, 0);
    }

    private static long insertReview(JdbcTemplate jdbc, ReviewJob job, ReviewKind kind, String itemKind) {
        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", job.getWorkspaceId());
        long sourceId = (job.getReviewId().getLeastSignificantBits() & Long.MAX_VALUE) | 1;
        Long itemId = jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class,
                job.getWorkspaceId(),
                itemKind,
                sourceId);
        if (itemId == null) throw new IllegalStateException("Fixture item was not inserted");
        boolean scan = kind == ReviewKind.SCAN;
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience,"
                        + "budget_usd) VALUES (?, ?, ?, ?, ?, 'test:1', 'REQUEST', now(), ?, ?, ?)",
                job.getReviewId(),
                job.getWorkspaceId(),
                itemId,
                itemKind,
                kind.name(),
                ReviewVersionKind.of(kind).name(),
                DefaultAudience.of(kind).name(),
                scan ? BigDecimal.TEN : null);
        return itemId;
    }

    /**
     * Inserts a run for a job that a test inserts with SQL, in the state that the job's status needs, and returns its
     * id for the job's {@code run_id}. The insert takes the job's {@code attempt} from the run: its
     * {@code lease_epoch - 1}.
     *
     * @param attempt the number of the attempt that holds or held the job; for a queued job, the number of the next one
     */
    public static UUID insertRun(JdbcClient jdbc, long workspaceId, UUID reviewId, String jobStatus, int attempt) {
        return insertRun(jdbc, workspaceId, reviewId, jobStatus, attempt, null);
    }

    /** A run that became available at {@code availableAt}, or now. An ended run is final, so it is set here. */
    public static UUID insertRun(
            JdbcClient jdbc,
            long workspaceId,
            UUID reviewId,
            String jobStatus,
            int attempt,
            @Nullable Instant availableAt) {
        UUID runId = UUID.randomUUID();
        String state = switch (jobStatus) {
            case "QUEUED" -> "QUEUED";
            case "RUNNING" -> "LEASED";
            default -> "ENDED";
        };
        jdbc.sql("""
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                    leased_until, available_at, stop_reason, created_at, started_at, ended_at)
                VALUES (:id, :ws, 'REVIEW', 'BATCH', :subject, :state, 0, :epoch,
                    CASE WHEN :state = 'LEASED' THEN clock_timestamp() + interval '10 minutes' END,
                    COALESCE(CAST(:available AS timestamptz), clock_timestamp()), :reason, clock_timestamp(),
                    CASE WHEN :state <> 'QUEUED' THEN clock_timestamp() END,
                    CASE WHEN :state = 'ENDED' THEN clock_timestamp() END)
                """)
                .param("id", runId)
                .param("ws", workspaceId)
                .param("subject", ReviewRunKind.subject(reviewId) + ":" + runId)
                .param("state", state)
                .param(
                        "reason",
                        state.equals("ENDED")
                                ? ReviewJobTerminal.endReason(ReviewJobStatus.valueOf(jobStatus))
                                        .name()
                                : null)
                .param("epoch", state.equals("QUEUED") ? attempt : ReviewRunKind.epoch(attempt))
                .param("available", availableAt == null ? null : Timestamp.from(availableAt), Types.TIMESTAMP)
                .update();
        return runId;
    }

    public static UUID insertRun(JdbcTemplate jdbc, long workspaceId, UUID reviewId, String jobStatus, int attempt) {
        return insertRun(JdbcClient.create(jdbc), workspaceId, reviewId, jobStatus, attempt);
    }

    /** Inserts the job's run in the state its status needs, unless it exists; see {@link #persistParent}. */
    public static ReviewJob persistRun(JdbcTemplate jdbc, ReviewJob job) {
        return persistRun(jdbc, job, 0);
    }

    /** As {@link #persistRun(JdbcTemplate, ReviewJob)}, with a new run that has spent {@code spent} retries. */
    public static ReviewJob persistRun(JdbcTemplate jdbc, ReviewJob job, int spent) {
        if (job.getRunId() == null) job.setRunId(UUID.randomUUID());
        String state = switch (job.getStatus()) {
            case QUEUED -> "QUEUED";
            case RUNNING -> "LEASED";
            default -> "ENDED";
        };
        String current = runState(jdbc, job);
        if (current != null) {
            agree(jdbc, job, current, state);
            return job;
        }
        jdbc.update(
                """
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                    leased_until, available_at, stop_reason, created_at, started_at, ended_at)
                VALUES (?, ?, 'REVIEW', 'BATCH', ?, ?, ?, ?,
                    CASE WHEN ? = 'LEASED' THEN clock_timestamp() + make_interval(secs => ?) END, clock_timestamp(),
                    ?, clock_timestamp(),
                    CASE WHEN ? <> 'QUEUED' THEN clock_timestamp() END,
                    CASE WHEN ? = 'ENDED' THEN clock_timestamp() END)
                """,
                job.getRunId(),
                job.getWorkspaceId(),
                ReviewRunKind.subject(job.getReviewId()) + ":" + job.getId(),
                state,
                spent,
                ReviewRunKind.epoch(job.getAttempt()),
                state,
                LEASE.toSeconds(),
                state.equals("ENDED")
                        ? ReviewJobTerminal.endReason(job.getStatus()).name()
                        : null,
                state,
                state);
        return job;
    }

    /**
     * Moves the run of a job that a test wrote directly to the state that its stored status needs, in the caller's
     * transaction: production writes a job and its run together, and the database refuses a commit where they
     * disagree.
     */
    public static void agree(JdbcTemplate jdbc, UUID jobId) {
        var row = jdbc.queryForMap(
                "SELECT status, run_id, workspace_id, review_id, attempt FROM review_job WHERE id=?", jobId);
        var job = new ReviewJob();
        job.setId(jobId);
        job.setRunId((UUID) Objects.requireNonNull(row.get("run_id")));
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.valueOf((String) Objects.requireNonNull(row.get("status"))));
        job.setWorkspaceId(((Number) Objects.requireNonNull(row.get("workspace_id"))).longValue());
        job.setReviewId((UUID) Objects.requireNonNull(row.get("review_id")));
        attempt(job, ((Number) Objects.requireNonNull(row.get("attempt"))).intValue());
        String state = switch (job.getStatus()) {
            case QUEUED -> "QUEUED";
            case RUNNING -> "LEASED";
            default -> "ENDED";
        };
        String current = runState(jdbc, job);
        if (current == null) return;
        agree(jdbc, job, current, state);
    }

    /**
     * Runs an {@code UPDATE review_job} that a test writes with SQL, and moves the run of each job it changed to agree,
     * in one transaction, as production writes a job and its run together.
     *
     * @return the jobs the update changed
     */
    public static List<UUID> updateJobs(JdbcTemplate jdbc, String update, Object... args) {
        return inTransaction(jdbc, () -> {
            List<UUID> changed = jdbc.query(update + " RETURNING id", (rs, row) -> rs.getObject(1, UUID.class), args);
            changed.forEach(jobId -> agree(jdbc, jobId));
            return changed;
        });
    }

    /**
     * Runs a test's own write of one job, for example through a {@code JdbcClient}, and moves the job's run to agree,
     * in one transaction.
     */
    public static void moveJob(JdbcTemplate jdbc, UUID jobId, Runnable update) {
        inTransaction(jdbc, () -> {
            update.run();
            agree(jdbc, jobId);
            return jobId;
        });
    }

    /**
     * Saves a job whose status a test set, and moves its run to agree, in one transaction of the application's
     * transaction manager. A new job's run is inserted first, since the job's {@code run_id} references it.
     *
     * @return the saved job
     */
    public static ReviewJob save(
            TransactionTemplate transactions, JdbcTemplate jdbc, ReviewJobRepository jobs, ReviewJob job) {
        return Objects.requireNonNull(transactions.execute(status -> {
            if (job.getRunId() == null || runState(jdbc, job) == null) persistRun(jdbc, job);
            ReviewJob saved = jobs.saveAndFlush(job);
            persistRun(jdbc, saved);
            return saved;
        }));
    }

    /**
     * Runs {@code work} in one transaction, or in the caller's when one is open: the database checks that a job and its
     * run agree when the transaction commits, so the writes that move them together must share it.
     */
    private static <T> T inTransaction(JdbcTemplate jdbc, Supplier<T> work) {
        // A JPA transaction binds its connection without marking it active for a DataSourceTransactionManager, which
        // would then commit that connection itself: inside a transaction, the work joins it directly.
        if (TransactionSynchronizationManager.isActualTransactionActive()) return work.get();
        var transactions =
                new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        return Objects.requireNonNull(transactions.execute(status -> work.get()));
    }

    /** Moves the job's existing run to {@code state}, as the transitions the job's status took would have. */
    private static void agree(JdbcTemplate jdbc, ReviewJob job, String current, String state) {
        if (current.equals("ENDED")) {
            String reason =
                    jdbc.queryForObject("SELECT stop_reason FROM agent_run WHERE id=?", String.class, job.getRunId());
            if (!state.equals("ENDED")
                    || !ReviewJobTerminal.endReason(job.getStatus()).name().equals(reason)) {
                // A fixture that changes an ended job uses a new run: the original run remains final.
                int nextAttempt = state.equals("ENDED") ? Math.max(job.getAttempt(), 0) : 0;
                UUID next = insertRun(
                        jdbc,
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getStatus().name(),
                        nextAttempt);
                job.setRunId(next);
                attempt(job, state.equals("QUEUED") ? -1 : nextAttempt);
                jdbc.update(
                        "UPDATE review_job SET run_id=?, attempt=? WHERE id=?", next, job.getAttempt(), job.getId());
            }
            return;
        }
        if (current.equals(state)) return;
        switch (state) {
            case "QUEUED" ->
                jdbc.update("UPDATE agent_run SET state='QUEUED', leased_until=NULL WHERE id=?", job.getRunId());
            case "LEASED" -> {
                jdbc.update(
                        "UPDATE agent_run SET state='LEASED', lease_epoch=lease_epoch+1, hold_reason=NULL,"
                                + " started_at=COALESCE(started_at,clock_timestamp()),"
                                + " leased_until=clock_timestamp()+make_interval(secs => ?) WHERE id=?",
                        LEASE.toSeconds(),
                        job.getRunId());
                claimed(jdbc, job);
            }
            default ->
                jdbc.update(
                        "UPDATE agent_run SET state='ENDED', leased_until=NULL, hold_reason=NULL, stop_reason=?,"
                                + " ended_at=clock_timestamp() WHERE id=?",
                        ReviewJobTerminal.endReason(job.getStatus()).name(),
                        job.getRunId());
        }
    }

    /** Hands the job's run to a new claim, as a requeue and the next claim do; the job keeps running under it. */
    public static int reclaim(JdbcTemplate jdbc, ReviewJob job) {
        return reclaim(jdbc, job, 0);
    }

    /**
     * Hands the job's run to a new claim after a requeue that spent a retry, as a lost attempt and the next claim do;
     * the job keeps running under it.
     */
    public static int retry(JdbcTemplate jdbc, ReviewJob job) {
        return reclaim(jdbc, job, 1);
    }

    /** Writes the number of the run's newest claim on the job, as the claim does; for a test that claims the run alone. */
    public static int claimed(JdbcTemplate jdbc, ReviewJob job) {
        int attempt = ReviewRunKind.attempt(fence(jdbc, job).epoch());
        jdbc.update("UPDATE review_job SET attempt=? WHERE id=?", attempt, job.getId());
        attempt(job, attempt);
        return attempt;
    }

    private static int reclaim(JdbcTemplate jdbc, ReviewJob job, int spends) {
        return inTransaction(jdbc, () -> {
            jdbc.update(
                    "UPDATE agent_run SET state='QUEUED', leased_until=NULL, attempt=attempt+? WHERE id=?"
                            + " AND state='LEASED'",
                    spends,
                    job.getRunId());
            jdbc.update(
                    "UPDATE agent_run SET state='LEASED', lease_epoch=lease_epoch+1,"
                            + " leased_until=clock_timestamp()+make_interval(secs => ?) WHERE id=?",
                    LEASE.toSeconds(),
                    job.getRunId());
            return claimed(jdbc, job);
        });
    }

    /** Gives a queued job one more attempt behind it, as a claim and a requeue of its run do. */
    public static void passAttempt(JdbcTemplate jdbc, ReviewJob job) {
        inTransaction(jdbc, () -> {
            jdbc.update(
                    "UPDATE agent_run SET state='LEASED', lease_epoch=lease_epoch+1, hold_reason=NULL, started_at=clock_timestamp(),"
                            + " leased_until=clock_timestamp()+make_interval(secs => ?) WHERE id=? AND state='QUEUED'",
                    LEASE.toSeconds(),
                    job.getRunId());
            jdbc.update("UPDATE agent_run SET state='QUEUED', leased_until=NULL WHERE id=?", job.getRunId());
            return claimed(jdbc, job);
        });
    }

    /** Moves the end of the job's lease; a time in the past lets it expire. */
    public static void leaseUntil(JdbcTemplate jdbc, ReviewJob job, Instant until) {
        jdbc.update(
                "UPDATE agent_run SET leased_until=? WHERE id=? AND state='LEASED'",
                Timestamp.from(until),
                job.getRunId());
    }

    /** Holds the job's queued run for {@code reason}, as a claim that finds no budget or no sandbox room does. */
    public static void hold(JdbcTemplate jdbc, ReviewJob job, AgentRunHold reason) {
        jdbc.update("UPDATE agent_run SET hold_reason=? WHERE id=? AND state='QUEUED'", reason.name(), job.getRunId());
    }

    /** The job's run state, or {@code null} when it has none. */
    public static @Nullable String runState(JdbcTemplate jdbc, ReviewJob job) {
        return jdbc
                .query("SELECT state FROM agent_run WHERE id=?", (rs, row) -> rs.getString(1), job.getRunId())
                .stream()
                .findFirst()
                .orElse(null);
    }
}
