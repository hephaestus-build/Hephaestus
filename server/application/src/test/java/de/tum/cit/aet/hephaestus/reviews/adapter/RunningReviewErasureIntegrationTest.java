package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings.Order;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedCopies;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewIssueNotes;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeQueryAdapter;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRuntimeRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** An erasure of reviewed work against the reviews of that work that still run, or that start beside it. */
class RunningReviewErasureIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final int ROUNDS = 3;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ResultStore store;

    @Autowired
    private PracticeStagingStore staging;

    @Autowired
    private ReviewService requests;

    @Autowired
    private ReviewJobCompletionService settlement;

    @Autowired
    private ReviewJobRepository jobRows;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private ReviewRuntimeRepository runtimeRows;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private DerivedResultEraser eraser;

    @Autowired
    private ConversationContextLocks context;

    @Autowired
    private SlackRetentionPurger retention;

    @Autowired
    private SlackChannelErasure channels;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private RestoredCollectionErasures collections;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private ResultMarkService marks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient sql;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    private Scenario base;
    private long workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        base = data.scenario();
        workspace = Objects.requireNonNull(base.workspace().getId());
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        // The runtime answers from the rows, as in production.
        var rows = new ReviewRuntimeQueryAdapter(
                jobRows, runtimeRows, agentRuns, mock(RunModelUsage.class), mock(ReviewTimingFactsQuery.class));
        when(runtime.runtime(anyLong(), any()))
                .thenAnswer(call -> rows.runtime(call.getArgument(0), call.getArgument(1)));
        when(runtime.activeJobIds(anyLong(), any()))
                .thenAnswer(call -> rows.activeJobIds(call.getArgument(0), call.getArgument(1)));
        when(runtime.unsettledJobIds(anyLong(), any()))
                .thenAnswer(call -> rows.unsettledJobIds(call.getArgument(0), call.getArgument(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"scm.pull_request", "chat.thread", "docs.document"})
    void shouldKeepNoResultOfTheErasedWorkWhenAReviewStoresItBesideTheErasure(String kind) {
        var other = running(kind.equals("chat.thread") ? "scm.pull_request" : "chat.thread");
        var current = new AtomicReference<>(running(kind));
        var refused = new AtomicReference<@Nullable RuntimeException>();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> erase(work(kind), hold),
                hold -> storeResult(current.get(), refused, hold),
                order -> {
                    assertThat(results(current.get())).as("results, %s", order).isZero();
                    // The review that stored first was still running, so it stops too.
                    assertThat(state(current.get())).as("review, %s", order).isEqualTo(tuple("RUNNING", true));
                    if (order == Order.ERASER_FIRST)
                        assertThat(refused.get()).as("the late result").isInstanceOf(ResponseStatusException.class);
                    else assertThat(refused.get()).as("the early result").isNull();
                    refused.set(null);
                    current.set(running(kind));
                });

        assertThat(state(other)).isEqualTo(tuple("RUNNING", false));
        // Without an erasure, a review of either work stores its result.
        for (var untouched : List.of(other, current.get())) {
            storeResult(untouched, refused, () -> {});
            assertThat(refused.get()).isNull();
            assertThat(results(untouched)).isOne();
        }
    }

    @ParameterizedTest
    @CsvSource({"REMOVED_HERE, true", "REMOVED_HERE, false", "TOO_OLD, true", "TOO_OLD, false"})
    void shouldKeepNoResultWhenAThreadIsErasedBesideItsReview(ItemErasure.Reason reason, boolean eraserFirst) {
        var review = reviewOfOldThread();
        var kept = running("chat.thread");
        var refused = new AtomicReference<@Nullable RuntimeException>();
        var erase = Tx.stopping(
                () -> {
                    if (reason == ItemErasure.Reason.TOO_OLD)
                        retention.purgeWorkspaceBefore(workspace, Instant.ofEpochSecond(1_700_000_001));
                    else channels.erase(workspace, "C-OLD", Instant.now());
                    return true;
                },
                "ORDER BY v.id FOR UPDATE");
        var admit = Tx.stopping(
                () -> {
                    storeResult(review, refused, () -> {});
                    return true;
                },
                "insert into result (");

        var outcome = eraserFirst
                ? meetings.meet(erase, Tx.running(admit.work()))
                : meetings.meet(admit, Tx.running(erase.work()));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(jdbc.queryForList("SELECT id FROM slack_thread WHERE id=?", Long.class, source(review)))
                .isEmpty();
        assertThat(state(review)).isEqualTo(tuple("RUNNING", true));
        assertThat(state(kept)).isEqualTo(tuple("RUNNING", false));
        assertThat(results(review)).isZero();
        if (eraserFirst) assertThat(refused.get()).isInstanceOf(ResponseStatusException.class);
        else assertThat(refused.get()).isNull();
    }

    @Test
    void shouldWithholdAnOrdinaryThreadResultWhileTheChannelIsPaused() {
        var review = reviewOfOldThread();
        jdbc.update(
                "UPDATE slack_monitored_channel SET consent_state='PAUSED' WHERE workspace_id=? AND slack_channel_id='C-OLD'",
                workspace);
        var refused = new AtomicReference<@Nullable RuntimeException>();
        storeResult(review, refused, () -> {});
        assertThat(refused.get()).isNull();
        assertThat(results(review)).isZero();
        assertThat(member(review)).isEqualTo(tuple("WITHHELD", "READINESS_REFUSED"));
    }

    private ReviewAdmissionData.Pending reviewOfOldThread() {
        new SlackThreadTestSupport(jdbc).seedChannel(workspace, "T1", "C-OLD", "ACTIVE");
        long id = sql.sql("INSERT INTO slack_thread(workspace_id,slack_channel_id,slack_thread_ts,last_ts)"
                        + " VALUES (:ws,'C-OLD','1700000000.000001','1700000000.000001') RETURNING id")
                .param("ws", workspace)
                .query(Long.class)
                .single();
        var work = data.onOtherWork(base, new ItemKind("chat.thread"), id);
        var pending = admissions.pending(
                work, Instant.now(), Objects.requireNonNull(base.account().getId()));
        admissions.running(pending, 1);
        return pending;
    }

    @Test
    void shouldClearOnlyCopiesOfTheExpiredThreadEvenWithoutResults() {
        var running = reviewOfOldThread();
        stage(running);
        keepCopies(running);
        var ended = admissions.pending(running.scenario(), Instant.now(), running.developerId());
        keepCopies(ended);
        finishJob(ended);
        endReview(ended);
        var other = running("chat.thread");
        stage(other);
        keepCopies(other);
        assertThat(stagedQuotes(running)).isTrue();
        assertThat(copies(ended)).isEqualTo(2);
        assertThat(results(running) + results(ended)).isZero();

        retention.purgeWorkspaceBefore(workspace, Instant.ofEpochSecond(1_700_000_001));

        assertThat(stagedQuotes(running)).isFalse();
        assertThat(member(running)).isEqualTo(tuple("WITHHELD", "CANCELLED"));
        assertThat(copies(ended)).isZero();
        assertThat(copies(running)).isEqualTo(2);
        settle();
        assertThat(copies(running)).isZero();
        assertThat(stagedQuotes(other)).isTrue();
        assertThat(copies(other)).isEqualTo(2);
    }

    private void finishJob(ReviewAdmissionData.Pending ended) {
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',completed_at=now(),processing_status='DONE' WHERE id=?",
                ended.jobId());
    }

    private void endReview(ReviewAdmissionData.Pending ended) {
        sql.sql("UPDATE review SET status='PARTIAL',stop_reason='EXECUTION_INCOMPLETE',completed_at=now()"
                        + " WHERE id=:id")
                .param("id", ended.review().getId())
                .update();
    }

    @Test
    void shouldStopOnlyTheReviewsOfTheErasedThreadsAndOfTheErasedPerson() {
        var erasedThread = running("chat.thread");
        var keptThread = running("chat.thread");

        erase(ErasedWork.of(new ItemKind("chat.thread"), List.of(source(erasedThread))), () -> {});

        assertThat(state(erasedThread)).isEqualTo(tuple("RUNNING", true));
        assertThat(state(keptThread)).isEqualTo(tuple("RUNNING", false));

        long stranger = Objects.requireNonNull(data.member(workspace).getId());
        erase(ErasedWork.THREADS.about(stranger, null), () -> {});
        assertThat(state(keptThread)).isEqualTo(tuple("RUNNING", false));

        erase(ErasedWork.THREADS.about(Objects.requireNonNull(keptThread.developerId()), null), () -> {});
        assertThat(state(keptThread)).isEqualTo(tuple("RUNNING", true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"scm.pull_request", "chat.thread", "docs.document"})
    void shouldClearEveryCopyOfTheErasedWork(String kind) {
        var running = running(kind);
        stage(running);
        keepCopies(running);
        var ended = running(kind);
        keepCopies(ended);
        if (kind.equals("scm.pull_request")) {
            sql.sql("""
                    UPDATE review_job SET capture = jsonb_build_object('unreadIssues',
                      '[{"reference":"org/docs#7","reason":"NOT_OPENED"},{"reference":"org/api#2","reason":"NO_ACCESS"}]'::jsonb)
                    WHERE id=:job
                    """).param("job", ended.jobId()).update();
            var notes = new ReviewIssueNotes(runtimeRows);
            var id = ended.review().getId();
            assertThat(notes.forReview(workspace, id, true))
                    .containsExactly(
                            "Hephaestus has no access to org/api#2 in this workspace.",
                            "Hephaestus does not open issues of other repositories. org/docs#7 belongs to a repository of this workspace.");
            assertThat(notes.forReview(workspace, id, false))
                    .containsExactly("Hephaestus did not read org/api#2.", "Hephaestus did not read org/docs#7.");
            assertThat(notes.forReview(workspace + 1, id, true)).isEmpty();
        }
        finishJob(ended);
        var other = running(kind.equals("chat.thread") ? "scm.pull_request" : "chat.thread");
        stage(other);
        keepCopies(other);

        erase(work(kind), () -> {});

        assertThat(stagedQuotes(running)).isFalse();
        assertThat(member(running)).isEqualTo(tuple("WITHHELD", "CANCELLED"));
        assertThat(copies(ended)).isZero();

        assertThat(runtimeRows.unreadIssues(workspace, ended.review().getId())).isEmpty();

        // The job of the stopped review was still active, so its settlement clears what it stored.
        settle();
        assertThat(copies(running)).isZero();
        assertThat(state(running)).isEqualTo(tuple("CANCELLED", true));

        assertThat(stagedQuotes(other)).isTrue();
        assertThat(member(other)).isEqualTo(tuple("STAGED", null));
        assertThat(copies(other)).isEqualTo(2);
    }

    @Test
    void shouldSettleAStoppedReviewThatReusedAnErasedResult() {
        var version = "reused-" + UUID.randomUUID();
        var scenario = on("scm.pull_request");
        var reused = data.result(scenario, ResultOutcome.NOT_MET, Instant.now(), Instant.now(), version);
        var pending = admissions.pending(
                scenario, Instant.now(), Objects.requireNonNull(base.account().getId()), version);
        admissions.running(pending, 1);
        admissions.assigned(
                pending,
                versions.create(new PracticeVersionService.NewPractice(
                        workspace,
                        "still-running",
                        scenario.item().getKind(),
                        DefinitionTestFixtures.definition(),
                        null,
                        1,
                        base.account().getId())));
        sql.sql("UPDATE review_item SET state='REUSED',result_id=:result WHERE review_id=:id AND practice_id=:practice")
                .param("result", reused.getId())
                .param("id", pending.review().getId())
                .param("practice", scenario.practice().getId())
                .update();

        erase(ErasedWork.CODE, () -> {});

        // The membership goes with the result that it reused.
        assertThat(member(pending)).isEqualTo(tuple("LISTED", null));
        settle();
        assertThat(state(pending)).isEqualTo(tuple("CANCELLED", true));
        assertThat(member(pending)).isEqualTo(tuple("WITHHELD", "CANCELLED"));
    }

    @ParameterizedTest
    @CsvSource({"QUEUED, DONE, CANCELLED", "RUNNING, DONE, CANCELLED", "COMPLETED, PENDING, COMPLETED"})
    void shouldStopTheResumedCompositionOfAnEndedReview(String job, String processing, String endedJob) {
        var resumed = running("scm.pull_request");
        keepCopies(resumed);
        // A feedback repair queues the settled job of an ended review again. The review keeps its status, and the job
        // keeps the practice that its runtime did not measure.
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status=?,processing_status=?,admission_attempt=1,"
                        + "admission_digest=repeat('d',64),completed_at=CASE WHEN ?='COMPLETED' THEN now() END,"
                        + "capture=jsonb_build_object('nonResults',jsonb_build_array(jsonb_build_object("
                        + "'practiceSlug',CAST(? AS text),'reason','TIMED_OUT'))) WHERE id=?",
                job,
                processing,
                job,
                resumed.scenario().practice().getSlug(),
                resumed.jobId());
        endReview(resumed);

        erase(ErasedWork.CODE, () -> {});

        // A composition that ended before the erasure still settles, and that clears its copies.
        if (processing.equals("PENDING")) settle();
        assertThat(copies(resumed)).isZero();
        assertThat(state(resumed)).isEqualTo(tuple("PARTIAL", true));
        assertThat(sql.sql("SELECT status FROM review_job WHERE id=:id")
                        .param("id", resumed.jobId())
                        .query(String.class)
                        .single())
                .isEqualTo(endedJob);
    }

    @Test
    void shouldLeaveNoOpenReviewWhenOneIsRequestedBesideTheErasure() {
        var request = request();
        var inTransaction = new AtomicReference<Runnable>(() -> {});
        var gone = new AtomicBoolean();
        answerPins(request, gone, new AtomicReference<>(() -> {}), inTransaction);
        var refused = new AtomicReference<@Nullable RuntimeException>();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                1,
                hold -> erase(ErasedWork.CODE, hold),
                hold -> {
                    inTransaction.set(hold);
                    try {
                        requests.request(request);
                    } catch (ReviewRequestRejected rejected) {
                        refused.set(rejected);
                    }
                },
                order -> {
                    if (order == Order.ERASER_FIRST) {
                        assertThat(refused.get())
                                .isInstanceOfSatisfying(
                                        ReviewRequestRejected.class,
                                        rejected -> assertThat(rejected.reason())
                                                .isEqualTo(ReviewRequestRejected.Reason.ERASURE_RUNNING));
                        assertThat(reviewsOf(request)).isEmpty();
                    } else {
                        assertThat(refused.get()).isNull();
                        assertThat(reviewsOf(request)).containsExactly(tuple("CANCELLED", true));
                    }
                    refused.set(null);
                });
    }

    /** A Slack channel removal shares the workspace row before it takes the fence, so the request waits at the row. */
    @Test
    void shouldRequestTheReviewAgainWhenItsWaitForTheWorkspaceTimesOut() throws Exception {
        var request = request();
        answerPins(request, new AtomicBoolean(), new AtomicReference<>(() -> {}), new AtomicReference<>(() -> {}));
        var holder = new AtomicInteger();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var removal = threads.submit(() -> transactions.executeWithoutResult(status -> {
                holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                jdbc.queryForList("SELECT id FROM workspace WHERE id=? FOR SHARE", request.workspaceId());
                held.countDown();
                await(release);
            }));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            var requested = threads.submit(() -> requests.request(request));
            awaitWaiters(holder.get(), true);
            // The first wait ends with a lock timeout while the removal still holds the row.
            awaitWaiters(holder.get(), false);
            assertThat(requested).isNotDone();
            release.countDown();

            removal.get(30, TimeUnit.SECONDS);
            assertThat(requested.get(30, TimeUnit.SECONDS)).isNotNull();
        } finally {
            release.countDown();
        }
        assertThat(reviewsOf(request)).hasSize(1);
    }

    private void awaitWaiters(int holder, boolean waiting) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (Boolean.valueOf(waiting)
                    .equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            holder))) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("a transaction waits for the workspace: expected " + waiting);
    }

    @Test
    void shouldRefuseTheReviewWhenAnErasureRemovedItsSourceSinceTheFirstRead() throws Exception {
        var request = request();
        var gone = new AtomicBoolean();
        var firstRead = new AtomicReference<Runnable>(() -> {});
        answerPins(request, gone, firstRead, new AtomicReference<>(() -> {}));
        var held = new CountDownLatch(1);
        var read = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var erasure = threads.submit(() -> erase(ErasedWork.CODE, () -> {
                held.countDown();
                // The source goes only after the request has read it.
                await(read);
                gone.set(true);
            }));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            firstRead.set(read::countDown);
            var requested = threads.submit(() -> requests.request(request));
            erasure.get(30, TimeUnit.SECONDS);

            assertThatThrownBy(() -> requested.get(30, TimeUnit.SECONDS))
                    .cause()
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            missing -> assertThat(missing.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        } finally {
            read.countDown();
        }
        assertThat(reviewsOf(request)).isEmpty();
    }

    /** A mark holds the review and the result, which the erasure of their document takes first. */
    @Test
    void shouldLeaveNoMarkWhenAResultIsMarkedBesideTheErasureOfItsDocument() {
        var connection = OutlineTestFixtures.connection(connections, base.workspace());
        var marked = new AtomicReference<>(resultOnADocument(connection));
        var refused = new AtomicReference<@Nullable RuntimeException>();
        long reader = Objects.requireNonNull(base.account().getId());

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    assertThat(collections.eraseAgain(
                                    workspace,
                                    connection.getId(),
                                    marked.get().document().getCollectionId()))
                            .isTrue();
                    hold.run();
                }),
                hold -> {
                    try {
                        transactions.executeWithoutResult(status -> {
                            marks.create(
                                    workspace,
                                    marked.get().result().getId(),
                                    ResultMarkKind.INCORRECT,
                                    reader,
                                    "The document says otherwise.");
                            hold.run();
                        });
                    } catch (EntityNotFoundException gone) {
                        refused.set(gone);
                    }
                },
                order -> {
                    var round = marked.get();
                    assertThat(exists(round.result())).as("result, %s", order).isFalse();
                    assertThat(sql.sql("SELECT COUNT(*) FROM result_mark WHERE result_id=:id")
                                    .param("id", round.result().getId())
                                    .query(Integer.class)
                                    .single())
                            .as("marks, %s", order)
                            .isZero();
                    assertThat(documents.existsById(round.document().getId()))
                            .as("document, %s", order)
                            .isFalse();
                    if (order == Order.ERASER_FIRST)
                        assertThat(refused.get()).as("the late mark").isNotNull();
                    else assertThat(refused.get()).as("the early mark").isNull();
                    refused.set(null);
                    marked.set(resultOnADocument(connection));
                });
    }

    private record OnADocument(OutlineDocument document, Result result) {}

    private OnADocument resultOnADocument(Connection connection) {
        var document = OutlineTestFixtures.document(documents, connection);
        var work = data.onOtherWork(base, new ItemKind("docs.document"), document.getId());
        return new OnADocument(document, data.result(work, ResultOutcome.NOT_MET, Instant.now()));
    }

    /** Work that its tool deleted ends its reviews by its own event. This erasure stops none. */
    @ParameterizedTest
    @CsvSource({"DELETED_AT_TOOL, false", "REMOVED_HERE, true"})
    void shouldStopTheOpenReviewOfADocumentOnlyWhenItIsRemovedHere(ItemErasure.Reason reason, boolean stopped) {
        var erased = running("docs.document");
        var kept = running("docs.document");

        transactions.executeWithoutResult(status -> modules.forEach(
                module -> module.erase(workspace, new ItemKind("docs.document"), List.of(source(erased)), reason)));

        assertThat(state(erased)).isEqualTo(tuple("RUNNING", stopped));
        assertThat(state(kept)).isEqualTo(tuple("RUNNING", false));
    }

    @Test
    void shouldForgetTheCapturedWorkOfAnOpenReviewWhenItsToolDeletedTheDocument() {
        var deleted = running("docs.document");
        var kept = running("docs.document");
        var deletedCopy = CapturedCopies.store(jdbc, workspace, deleted.jobId());
        var keptCopy = CapturedCopies.store(jdbc, workspace, kept.jobId());
        var ended = running("docs.document");
        var sealed = running("docs.document");
        ReviewStepFixtures.store(workspace, deleted.jobId(), deletedCopy);
        ReviewStepFixtures.store(workspace, kept.jobId(), keptCopy);
        ReviewStepFixtures.store(workspace, ended.jobId(), UUID.randomUUID());
        ReviewStepFixtures.store(workspace, sealed.jobId(), UUID.randomUUID());
        jdbc.update(
                "UPDATE review_job SET admission_attempt=1,admission_digest=repeat('d',64) WHERE id=?", sealed.jobId());
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status='COMPLETED',processing_status='DONE',completed_at=now() WHERE id=?",
                ended.jobId());

        transactions.executeWithoutResult(status -> modules.forEach(module -> module.erase(
                workspace,
                new ItemKind("docs.document"),
                List.of(source(deleted), source(ended), source(sealed)),
                ItemErasure.Reason.DELETED_AT_TOOL)));

        assertThat(CapturedCopies.withFiles(jdbc, deleted.jobId(), kept.jobId()))
                .containsExactly(keptCopy);
        assertThat(ReviewStepFixtures.withContents(deleted.jobId(), kept.jobId(), ended.jobId(), sealed.jobId()))
                .as("a review with final results keeps the contents of its steps for their time")
                .containsExactlyInAnyOrder(kept.jobId(), ended.jobId(), sealed.jobId());
    }

    private void settle() {
        ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
        settlement.tick();
    }

    private static ErasedWork work(String kind) {
        return switch (kind) {
            case "scm.pull_request" -> ErasedWork.CODE;
            case "docs.document" -> ErasedWork.DOCUMENTS;
            default -> ErasedWork.THREADS;
        };
    }

    private void erase(ErasedWork work, Runnable hold) {
        transactions.executeWithoutResult(status -> {
            context.exclude(List.of(workspace));
            eraser.erase(workspace, work);
            hold.run();
        });
    }

    private Scenario on(String kind) {
        return data.onOtherWork(
                base, new ItemKind(kind), ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE));
    }

    private ReviewAdmissionData.Pending running(String kind) {
        var pending = admissions.pending(
                on(kind), Instant.now(), Objects.requireNonNull(base.account().getId()));
        admissions.running(pending, 1);
        return pending;
    }

    private static long source(ReviewAdmissionData.Pending pending) {
        return Objects.requireNonNull(pending.scenario().item().getSourceId());
    }

    /** Stores a result as the review's attempt does. A refusal is recorded; a database error fails the pair. */
    private void storeResult(
            ReviewAdmissionData.Pending pending, AtomicReference<@Nullable RuntimeException> refused, Runnable hold) {
        try {
            transactions.executeWithoutResult(status -> {
                store.admit(
                        workspace,
                        pending.review().getId(),
                        pending.jobId(),
                        1,
                        List.of(admissions.candidate(pending, ResultOutcome.NOT_MET)));
                hold.run();
            });
        } catch (RuntimeException refusal) {
            for (Throwable cause = refusal; cause != null; cause = cause.getCause())
                if (cause instanceof SQLException) throw refusal;
            refused.set(refusal);
        }
    }

    private void stage(ReviewAdmissionData.Pending pending) {
        var candidate = admissions.candidate(pending, ResultOutcome.NOT_MET);
        staging.stage(
                workspace,
                pending.jobId(),
                new PracticeStagingStore.StagedPractice(
                        new ReviewAssignmentId(pending.review().getId(), candidate.practiceId(), candidate.itemId()),
                        1,
                        "a".repeat(64),
                        candidate,
                        json.createObjectNode().put("quote", "a quote"),
                        null,
                        null));
    }

    /** The output of the job and its copy of the work. */
    private void keepCopies(ReviewAdmissionData.Pending pending) {
        sql.sql("UPDATE review_job SET output='{\"rawOutput\":\"a quote\"}'::jsonb WHERE id=:id")
                .param("id", pending.jobId())
                .update();
        sql.sql("INSERT INTO review_composition_basis(job_id,workspace_id,admission_attempt,basis_version,basis_digest,"
                        + "copy_id,expires_at,copies,tools,payload) VALUES(:job,:ws,1,2,:digest,:copy,"
                        + "now()+interval '1 day','[]'::jsonb,'[]'::jsonb,'{\"files\":{\"work\":\"a quote\"}}'::jsonb)")
                .param("job", pending.jobId())
                .param("ws", workspace)
                .param("digest", "b".repeat(64))
                .param("copy", UUID.randomUUID())
                .update();
    }

    private int copies(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT (SELECT COUNT(*) FROM review_job WHERE id=:id AND output IS NOT NULL)"
                        + " + (SELECT COUNT(*) FROM review_composition_basis WHERE job_id=:id)")
                .param("id", pending.jobId())
                .query(Integer.class)
                .single();
    }

    private boolean stagedQuotes(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT " + EndedVersionRepository.STAGED_CONTENT + " FROM review_item m WHERE m.review_id=:id")
                .param("id", pending.review().getId())
                .query(Boolean.class)
                .single();
    }

    private Tuple member(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT state,reason FROM review_item WHERE review_id=:id")
                .param("id", pending.review().getId())
                .query((row, number) -> tuple(row.getString(1), row.getString(2)))
                .single();
    }

    private int results(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT COUNT(*) FROM result WHERE review_id=:id")
                .param("id", pending.review().getId())
                .query(Integer.class)
                .single();
    }

    private boolean exists(Result result) {
        return sql.sql("SELECT EXISTS(SELECT 1 FROM result WHERE id=:id)")
                .param("id", result.getId())
                .query(Boolean.class)
                .single();
    }

    /** The status of the review, and whether it was told to stop. */
    private Tuple state(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT status,cancel_requested FROM review WHERE id=:id")
                .param("id", pending.review().getId())
                .query((row, number) -> tuple(row.getString(1), row.getBoolean(2)))
                .single();
    }

    private List<Tuple> reviewsOf(ReviewRequest request) {
        return sql.sql("SELECT status,cancel_requested FROM review WHERE workspace_id=:ws AND item_id=:item")
                .param("ws", workspace)
                .param("item", request.itemId())
                .query((row, number) -> tuple(row.getString(1), row.getBoolean(2)))
                .list();
    }

    private ReviewRequest request() {
        when(budget.canRequest(workspace, ReviewKind.ITEM, null)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        return ReviewRequest.builder()
                .workspaceId(workspace)
                .itemId(Objects.requireNonNull(base.item().getId()))
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .requestedById(base.account().getId())
                .practiceIds(List.of(base.practice().getId()))
                .build();
    }

    /**
     * The source answers until it is gone. A pin in the recording transaction runs {@code inTransaction}, and any other
     * pin {@code unlocked}.
     */
    private void answerPins(
            ReviewRequest request,
            AtomicBoolean gone,
            AtomicReference<Runnable> unlocked,
            AtomicReference<Runnable> inTransaction) {
        var ref = productItems.require(workspace, request.itemId());
        // Without an author, the practice of an author is withheld and the review ends at once.
        var snapshot = ItemFixtures.snapshot(ref, Map.of("state", "OPEN", "draft", "false"))
                .version(new ItemVersion("selected-version", null))
                .roles(List.of(new RoleHolder(AboutRole.AUTHOR, linkedAuthor(), true, false)))
                .build();
        doAnswer(call -> {
                    if (gone.get())
                        throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "The source is gone");
                    (TransactionSynchronizationManager.isActualTransactionActive() ? inTransaction : unlocked)
                            .get()
                            .run();
                    return snapshot;
                })
                .when(productItems)
                .pin(eq(ref), isNull());
        doAnswer(call -> {
                    Set<SourceKind> kinds = call.getArgument(1);
                    return new ProductItemQuery.FingerprintRead(
                            kinds.stream().collect(Collectors.toMap(kind -> kind, kind -> "read")), null);
                })
                .when(productItems)
                .read(eq(ref), any(), isNull(), isNull());
    }

    /** The provider account that the developer of the reviewed work has linked. */
    private PersonIdentity linkedAuthor() {
        long provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        String subject = "author-" + base.account().getId();
        var link = new Identity();
        link.setAccount(base.account());
        link.setProviderId(provider);
        link.setProviderUserKey(subject);
        identities.saveAndFlush(link);
        return new PersonIdentity(provider, subject, null);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
