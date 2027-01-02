package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationErasureInterleavings.Order;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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

/** An erasure of reviewed work against the reviews of that work that still run, or that start beside it. */
class RunningReviewErasureIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    private static final int ROUNDS = 3;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewService requests;

    @Autowired
    private RunStatistics statistics;

    @Autowired
    private DerivedCheckEraser eraser;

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
    private CheckMarkService marks;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient sql;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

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
        // The runtime answers from the rows, as in production.
        when(runtime.activeJobIds(anyLong(), any()))
                .thenAnswer(call -> statistics.activeRunsOf(call.getArgument(0), call.getArgument(1)));
    }

    @Test
    void withdrawsOnlyProofThatQuotesThePersonAndKeepsWhatOthersWroteAboutIt(
            @Autowired ReviewText text, @Autowired @FixtureSql.Rows JdbcTemplate rows) {
        var pending = running(base);
        var check = admissions
                .admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET))
                .getFirst();
        var other = data.check(on(ItemKind.GITHUB_PULL_REQUEST), CheckOutcome.NOT_MET, Instant.now());
        String quoted = "Check the changed branch";
        String comment = "I disagree with: " + quoted;
        String reason = "The author wrote: " + quoted;
        String removal = "It is right to say: " + quoted;
        var reply = PracticeModelTestFixtures.response(rows, other, comment);
        var mark = UUID.randomUUID();
        rows.update("""
            INSERT INTO check_mark(id,workspace_id,check_id,kind,reason,created_at,removed_at,removal_reason)
            VALUES (?,?,?,'INCORRECT',?,now(),now(),?)
            """, mark, workspace, other.getId(), reason, removal);
        var author = new PersonScope(base.account().getId(), List.of(), List.of());
        var request = new TextErasure.Request(UUID.randomUUID(), workspace, author);
        var originals = new ArrayList<String>();
        text.collect(request, originals::add);
        assertThat(originals).contains(comment).doesNotContain(quoted, reason, removal);

        assertThat(text.replace(request, value -> value.replace(quoted, "[erased]")))
                .isPositive();
        assertThat(text.replace(request, value -> value.replace(quoted, "[erased]")))
                .isZero();

        assertThat(rows.queryForList(
                        "SELECT id FROM review_check WHERE workspace_id=? AND id IN (?,?)",
                        UUID.class,
                        workspace,
                        check,
                        other.getId()))
                .containsExactly(other.getId());
        assertThat(rows.queryForObject(
                        "SELECT comment FROM feedback_response WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace,
                        reply))
                .isEqualTo(comment);
        assertThat(rows.queryForMap(
                        "SELECT reason,removal_reason FROM check_mark WHERE workspace_id=? AND id=?", workspace, mark))
                .containsEntry("reason", reason)
                .containsEntry("removal_reason", removal);
    }

    @ParameterizedTest
    @ValueSource(strings = {ItemKind.GITHUB_PULL_REQUEST, "slack.thread", ItemKind.DOCUMENT})
    void shouldKeepNoCheckOfTheErasedWorkWhenAReviewStoresItBesideTheErasure(String kind) {
        var other = running(kind.equals("slack.thread") ? ItemKind.GITHUB_PULL_REQUEST : "slack.thread");
        var current = new AtomicReference<>(running(kind));
        var refused = new AtomicReference<@Nullable RuntimeException>();

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> erase(work(kind), hold),
                hold -> storeCheck(current.get(), refused, hold),
                order -> {
                    assertThat(checks(current.get())).as("checks, %s", order).isZero();
                    // The review that stored first was still running, so it stops too.
                    assertThat(state(current.get())).as("review, %s", order).isEqualTo(tuple("CANCELLED", true));
                    if (order == Order.ERASER_FIRST)
                        assertThat(refused.get()).as("the late check").isInstanceOf(IllegalArgumentException.class);
                    else assertThat(refused.get()).as("the early check").isNull();
                    refused.set(null);
                    current.set(running(kind));
                });

        assertThat(state(other)).isEqualTo(tuple("RUNNING", false));
        // Without an erasure, a review of either work stores its check.
        for (var untouched : List.of(other, current.get())) {
            storeCheck(untouched, refused, () -> {});
            assertThat(refused.get()).isNull();
            assertThat(checks(untouched)).isOne();
        }
    }

    @ParameterizedTest
    @CsvSource({"REMOVED_HERE, true", "REMOVED_HERE, false", "TOO_OLD, true", "TOO_OLD, false"})
    void shouldKeepNoCheckWhenAThreadIsErasedBesideItsReview(ItemErasure.Reason reason, boolean eraserFirst) {
        var review = reviewOfOldThread();
        var kept = running("slack.thread");
        var refused = new AtomicReference<@Nullable RuntimeException>();
        var erase = Tx.stopping(
                () -> {
                    if (reason == ItemErasure.Reason.TOO_OLD)
                        retention.purgeWorkspaceBefore(workspace, Instant.ofEpochSecond(1_700_000_001));
                    else channels.erase(workspace, "C-OLD", Instant.now(), EventSteps.untracked());
                    return true;
                },
                "ORDER BY v.id FOR UPDATE");
        var admit = Tx.stopping(
                () -> {
                    storeCheck(review, refused, () -> {});
                    return true;
                },
                "insert into review_check (");

        var outcome = eraserFirst
                ? meetings.meet(erase, Tx.running(admit.work()))
                : meetings.meet(admit, Tx.running(erase.work()));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT id FROM slack.thread WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        workspace,
                        itemId(review)))
                .isEmpty();
        assertThat(state(review)).isEqualTo(tuple("CANCELLED", true));
        assertThat(state(kept)).isEqualTo(tuple("RUNNING", false));
        assertThat(checks(review)).isZero();
        if (eraserFirst) assertThat(refused.get()).isInstanceOf(IllegalArgumentException.class);
        else assertThat(refused.get()).isNull();
    }

    private ReviewAdmissionData.Pending reviewOfOldThread() {
        long connection = SlackThreadTestSupport.connect(connections, workspace, "T1")
                .connection()
                .connectionId();
        var slack = new SlackThreadTestSupport(jdbc, connection);
        slack.seedChannel(workspace, "T1", "C-OLD", "ACTIVE");
        var thread = slack.seedThread(workspace, "C-OLD", "1700000000.000001", "1700000000.000001", 1, "{}");
        var work = selected(thread.itemId());
        var pending = admissions.pending(
                work, Instant.now(), Objects.requireNonNull(base.account().getId()));
        admissions.running(pending);
        assertThat(statistics.activeRunsOf(workspace, pending.review().getId()))
                .as("the review has an open run")
                .hasSize(1);
        return pending;
    }

    @Test
    void shouldStopOnlyTheReviewsOfTheErasedThreadsAndOfTheErasedPerson() {
        var erasedThread = running("slack.thread");
        var keptThread = running("slack.thread");

        erase(ErasedWork.of(new ItemKind("slack.thread"), List.of(itemId(erasedThread))), () -> {});

        assertThat(state(erasedThread)).isEqualTo(tuple("CANCELLED", true));
        assertThat(state(keptThread)).isEqualTo(tuple("RUNNING", false));

        long stranger = Objects.requireNonNull(data.member(workspace).getId());
        erase(ErasedWork.THREADS.about(stranger, List.of(), null), () -> {});
        assertThat(state(keptThread)).isEqualTo(tuple("RUNNING", false));

        erase(ErasedWork.THREADS.about(Objects.requireNonNull(keptThread.developerId()), List.of(), null), () -> {});
        assertThat(state(keptThread)).isEqualTo(tuple("CANCELLED", true));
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
                hold -> erase(work(ItemKind.GITHUB_PULL_REQUEST), hold),
                hold -> {
                    inTransaction.set(hold);
                    try {
                        OrganizationJobs.workspace(request.workspaceId()).call(() -> requests.request(request));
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
            var removal = threads.submit(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                jdbc.queryForList("SELECT id FROM workspace WHERE id=? FOR SHARE", request.workspaceId());
                held.countDown();
                await(release);
            })));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            var requested = threads.submit(OrganizationJobs.captureCall(
                    () -> OrganizationJobs.workspace(request.workspaceId()).call(() -> requests.request(request))));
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
            var erasure =
                    threads.submit(OrganizationJobs.capture(() -> erase(work(ItemKind.GITHUB_PULL_REQUEST), () -> {
                        held.countDown();
                        // The source goes only after the request has read it.
                        await(read);
                        gone.set(true);
                    })));
            assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
            firstRead.set(read::countDown);
            var requested = threads.submit(OrganizationJobs.captureCall(
                    () -> OrganizationJobs.workspace(request.workspaceId()).call(() -> requests.request(request))));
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

    /** A mark holds the review and the check, which the erasure of their document takes first. */
    @Test
    void shouldLeaveNoMarkWhenACheckIsMarkedBesideTheErasureOfItsDocument() {
        var connection = OutlineTestFixtures.connection(connections, base.workspace());
        var marked = new AtomicReference<>(checkOnADocument(connection));
        var refused = new AtomicReference<@Nullable RuntimeException>();
        long reader = Objects.requireNonNull(base.account().getId());

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> OrganizationJobs.workspace(workspace)
                        .run(() -> transactions.executeWithoutResult(status -> {
                            assertThat(collections.eraseAgain(
                                            workspace,
                                            connection.getId(),
                                            marked.get().document().getCollectionId()))
                                    .isTrue();
                            hold.run();
                        })),
                hold -> {
                    try {
                        OrganizationJobs.workspace(workspace)
                                .run(() -> transactions.executeWithoutResult(status -> {
                                    marks.create(
                                            workspace,
                                            marked.get().check().getId(),
                                            CheckMarkKind.INCORRECT,
                                            reader,
                                            "The document says otherwise.");
                                    hold.run();
                                }));
                    } catch (EntityNotFoundException gone) {
                        refused.set(gone);
                    }
                },
                order -> {
                    var round = marked.get();
                    assertThat(exists(round.check())).as("check, %s", order).isFalse();
                    assertThat(sql.sql("SELECT COUNT(*) FROM check_mark WHERE check_id=:id")
                                    .param("id", round.check().getId())
                                    .query(Integer.class)
                                    .single())
                            .as("marks, %s", order)
                            .isZero();
                    assertThat(OrganizationJobs.workspace(workspace)
                                    .call(() -> documents.existsById(
                                            round.document().getId())))
                            .as("document, %s", order)
                            .isFalse();
                    if (order == Order.ERASER_FIRST)
                        assertThat(refused.get()).as("the late mark").isNotNull();
                    else assertThat(refused.get()).as("the early mark").isNull();
                    refused.set(null);
                    marked.set(checkOnADocument(connection));
                });
    }

    private record OnADocument(OutlineDocument document, ReviewCheck check) {}

    private OnADocument checkOnADocument(Connection connection) {
        var document = OutlineTestFixtures.document(documents, connection);
        var work = selected(Objects.requireNonNull(document.getItemId()));
        return new OnADocument(document, data.check(work, CheckOutcome.NOT_MET, Instant.now()));
    }

    /** Work that its tool deleted ends its reviews by its own event. This erasure stops none. */
    @ParameterizedTest
    @CsvSource({"DELETED_AT_TOOL, false", "REMOVED_HERE, true"})
    void shouldStopTheOpenReviewOfADocumentOnlyWhenItIsRemovedHere(ItemErasure.Reason reason, boolean stopped) {
        var connection = OutlineTestFixtures.connection(connections, base.workspace());
        var erased = runningDocument(connection);
        var kept = runningDocument(connection);

        transactions.executeWithoutResult(status ->
                modules.forEach(module -> module.eraseDocuments(connection.toRef(), List.of(itemId(erased)), reason)));

        assertThat(state(erased)).isEqualTo(tuple(stopped ? "CANCELLED" : "RUNNING", stopped));
        assertThat(state(kept)).isEqualTo(tuple("RUNNING", false));
    }

    @Test
    void aReviewShowsTheWorkOfItsSourceWithoutAnItemReference(@Autowired ReviewedWork reviews) {
        var shown = running("slack.thread");
        var other = running("slack.thread");
        readAndClosed(shown);
        readAndClosed(other);
        var writer = linkedAuthor();
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key) VALUES (?,?,2,?)
                """, workspace, shown.review().getId(), SourceDependencies.writer(writer));
        var person = new PersonScope(null, List.of(writer), List.of());

        OrganizationJobs.workspace(workspace)
                .run(() -> transactions.executeWithoutResult(
                        status -> assertThat(reviews.of(workspace, person)).containsOnlyKeys(itemId(shown))));
    }

    /** The steps and the closures of a run can quote the work that it read. */
    @Test
    void shouldDeleteTheStepsAndTheClosuresOfTheErasedThreadOnly() {
        var erased = running("slack.thread");
        var kept = running("slack.thread");
        for (var review : List.of(erased, kept)) readAndClosed(review);

        transactions.executeWithoutResult(status -> {
            context.exclude(List.of(workspace));
            modules.forEach(module -> module.erase(
                    workspace, new ItemKind("slack.thread"), List.of(itemId(erased)), ItemErasure.Reason.REMOVED_HERE));
        });

        assertThat(copies(erased)).isEqualTo(tuple(0, 0, 0, "deleted"));
        assertThat(copies(kept)).isEqualTo(tuple(1, 1, 1, "ready"));
        assertThat(state(erased)).isEqualTo(tuple("CANCELLED", true));
        assertThat(state(kept)).isEqualTo(tuple("RUNNING", false));
    }

    /** The account of the thread is another person's. Only the copy that the run reads names the Slack user. */
    @Test
    void shouldStoreNoResultOfARunningReviewAfterASlackUserWithoutAnAccountOptsOut(
            @Autowired SlackPersonErasureService optOuts, @Autowired OwnerScope owners) {
        var read = running("slack.thread");
        var other = running("slack.thread");
        readAndClosed(read);
        readAndClosed(other);
        wroteIn(read, "U-LEFT");
        wroteIn(other, "U-STAYS");
        var early = admissions.admit(read, admissions.candidate(read, CheckOutcome.NOT_MET));
        assertThat(early).isNotEmpty();

        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(workspace);
            optOuts.erasePerson(workspace, "T1", null, "U-LEFT");
        });

        assertThat(state(read)).isEqualTo(tuple("CANCELLED", true));
        assertThat(copies(read)).isEqualTo(tuple(0, 0, 0, "deleted"));
        assertThat(checks(read)).as("what the run had stored").isZero();
        var refused = new AtomicReference<@Nullable RuntimeException>();
        storeCheck(read, refused, () -> {});
        assertThat(refused.get()).as("the late result").isInstanceOf(IllegalArgumentException.class);
        assertThat(checks(read)).isZero();

        assertThat(state(other)).isEqualTo(tuple("RUNNING", false));
        assertThat(copies(other)).isEqualTo(tuple(1, 1, 1, "ready"));
        storeCheck(other, refused, () -> {});
        assertThat(checks(other)).as("the result of the other run").isPositive();
    }

    /** The source that {@code SlackDiscussion} names for each message of the thread that a review reads. */
    private void wroteIn(ReviewAdmissionData.Pending pending, String slackUser) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key) VALUES (?,?,2,?)",
                        workspace,
                        pending.review().getId(),
                        SlackDependencies.author(workspace, "T1", slackUser));
    }

    /** Gives the open run of the review a copy of its item, a step and a closed target. */
    private static void readAndClosed(ReviewAdmissionData.Pending pending) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var review = pending.review().getId();
        long ws = pending.review().getWorkspaceId();
        long item = Objects.requireNonNull(pending.scenario().item().getId());
        var run = owner.queryForObject(
                "SELECT run_id FROM review_assignment WHERE review_id=? AND ended_at IS NULL", UUID.class, review);
        // The runtime names the copy that the review reads by the review.
        owner.update("""
                INSERT INTO artifact(organization_id,workspace_id,id,review_id,request_key,state,created_at,expires_at,
                    object_version,object_key,metadata)
                SELECT organization_id,id,?,?,?,'ready',now(),now()+interval '1 day','1',decode(repeat('00',65),'hex'),'{}'
                FROM workspace WHERE id=?
                """, review, review, review.toString(), ws);
        owner.update(
                "INSERT INTO artifact_dependency(workspace_id,artifact_id,ordinal,source_key) VALUES (?,?,1,?)",
                ws,
                review,
                SourceDependencies.item(ws, item));
        owner.update("UPDATE review SET runtime_pin='{}',runtime_manifest_id=? WHERE id=?", review, review);
        owner.update("""
                INSERT INTO run_event(workspace_id,run_id,position,digest,event)
                VALUES (?,?,1,repeat('a',64),'{"kind":"progress"}')
                """, ws, run);
        owner.update("""
                INSERT INTO review_target(id,workspace_id,review_id,run_id,practice_version_id,practice_id,item_id,
                    closed_at,closure_digest,closure)
                SELECT ?,workspace_id,review_id,?,practice_version_id,practice_id,?,now(),repeat('a',64),'{"kind":"unchecked"}'
                FROM review_practice WHERE workspace_id=? AND review_id=?
                """, UUID.randomUUID(), run, item, ws, review);
    }

    /** The steps, the closures and the pin of the review, and the state of the copy that it read. */
    private static Tuple copies(ReviewAdmissionData.Pending pending) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        """
                        SELECT (SELECT count(*) FROM run_event e JOIN review_assignment a USING (workspace_id,run_id)
                                WHERE a.review_id=v.id),
                               (SELECT count(*) FROM review_target t WHERE t.review_id=v.id
                                    AND (t.closure IS NOT NULL OR t.closure_digest IS NOT NULL)),
                               num_nonnulls(v.runtime_pin),
                               (SELECT state FROM artifact c WHERE (c.workspace_id,c.id)=(v.workspace_id,v.id))
                        FROM review v WHERE v.id=?
                        """,
                        (row, number) -> tuple(row.getInt(1), row.getInt(2), row.getInt(3), row.getString(4)),
                        pending.review().getId()));
    }

    private static ErasedWork work(String kind) {
        return new ErasedWork(kind, null, null, List.of(), null, null);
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

    private Scenario selected(long itemId) {
        return new Scenario(
                base.workspace(),
                base.account(),
                base.practice(),
                WorkFixtures.item(items, workspace, itemId).orElseThrow());
    }

    private ReviewAdmissionData.Pending runningDocument(Connection connection) {
        var document = OutlineTestFixtures.document(documents, connection);
        return running(selected(Objects.requireNonNull(document.getItemId())));
    }

    private ReviewAdmissionData.Pending running(String kind) {
        return running(on(kind));
    }

    private ReviewAdmissionData.Pending running(Scenario work) {
        var pending = admissions.pending(
                work, Instant.now(), Objects.requireNonNull(base.account().getId()));
        admissions.running(pending);
        assertThat(statistics.activeRunsOf(workspace, pending.review().getId()))
                .as("the review has an open run")
                .hasSize(1);
        return pending;
    }

    private static long itemId(ReviewAdmissionData.Pending pending) {
        return Objects.requireNonNull(pending.scenario().item().getId());
    }

    /** Stores a check as the run of the review does. A refusal is recorded; a database error fails the pair. */
    private void storeCheck(
            ReviewAdmissionData.Pending pending, AtomicReference<@Nullable RuntimeException> refused, Runnable hold) {
        try {
            transactions.executeWithoutResult(status -> {
                admissions.admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET));
                hold.run();
            });
        } catch (RuntimeException refusal) {
            for (Throwable cause = refusal; cause != null; cause = cause.getCause())
                if (cause instanceof SQLException) throw refusal;
            refused.set(refusal);
        }
    }

    private int checks(ReviewAdmissionData.Pending pending) {
        return sql.sql("SELECT COUNT(*) FROM review_check WHERE review_id=:id")
                .param("id", pending.review().getId())
                .query(Integer.class)
                .single();
    }

    private boolean exists(ReviewCheck check) {
        return sql.sql("SELECT EXISTS(SELECT 1 FROM review_check WHERE id=:id)")
                .param("id", check.getId())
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
        published.use(
                workspace,
                PublishedCriteria.InUse.builder()
                        .workflow(ReviewIntegrationData.WORKFLOW)
                        .item("pull_request")
                        .build());
        when(budget.canRequest(workspace)).thenReturn(true);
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
                .workflows(List.of(ReviewIntegrationData.WORKFLOW))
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
        var ref = OrganizationJobs.workspace(workspace).call(() -> productItems.require(workspace, request.itemId()));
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
    }

    /** The provider account that the developer of the reviewed work has linked. */
    private PersonIdentity linkedAuthor() {
        long provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        String subject = Long.toString(
                7_000_000_000L + Objects.requireNonNull(base.account().getId()));
        var link = new Identity();
        link.setAccount(base.account());
        link.setServerId(provider);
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
