package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewAnswers;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.context.RecordedManifest;
import de.tum.cit.aet.hephaestus.reviews.handler.AnswerAdmission;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCompletionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxReviewClaims;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultErasureCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewAnswerFixtures.PracticeAnswer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One item review from the worker's admission to its posted copy on the pull request. Admission, preparation, the
 * gate, the target resolver and the send state machine are the application's own beans; only GitHub's GraphQL
 * transport is scripted.
 */
class ReviewToDeliveryContractIntegrationTest extends BaseIntegrationTest {
    private static final String RECORD = "context/pull-request.md";
    private static final String QUOTE = "The export handler now catches the failure and returns without its cause.";
    private static final String SUMMARY = "Keep the failure cause when the export handler gives up.";
    private static final String TREE_SOURCE = "scm.repository.tree";
    private static final String TREE_HEAD = SandboxLayout.REPO_MOUNT_RELATIVE + ".git/HEAD";
    private static final String TREE_FILE = "export.txt";
    private static final String UNCITED_FILE = "uncited.txt";
    private static final String CHANGE_RECORD = "context/change.json";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ResultAdmissionService admission;

    @Autowired
    private JobEvidenceFiles files;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ReviewJobAssignments assignments;

    @Autowired
    private ReviewStart reviewStart;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private ResultRepository results;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private HistoryCustodyQuery custody;

    @Autowired
    private FeedbackSendQueue sendQueue;

    @Autowired
    private ScmItemService itemSource;

    @Autowired
    private ItemRepository items;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private FeedbackStoreService feedbackStore;

    @Autowired
    private CredentialBundleConverter credentials;

    private boolean silencedBefore;

    @Autowired
    private ReviewRunKind reviewRuns;

    @Autowired
    private AgentRunReaper reaper;

    @Autowired
    private ReviewJobCompletionService completion;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private FeedbackCopiedIdentities copiedIdentities;

    @BeforeEach
    void deliverPublicCopies() {
        // A new instance starts silenced, and so does the test database; these tests assert what is posted.
        silencedBefore = SilentModeRows.isOn(jdbc);
        silence(false);
    }

    @AfterEach
    void restoreInstanceSettings() {
        silence(silencedBefore);
        ReviewHistoryStartRows.set(jdbc, null);
    }

    /**
     * A save holds the copy fence in its transaction, then its admission policy reads custody through a lease. If an
     * erasure queued behind that transaction meanwhile, the read runs under the save's own hold instead of waiting
     * behind the erasure for good: the save completes, and the erasure goes next.
     */
    @Test
    void shouldCompleteASaveThatAnErasureQueuedBehind() throws Exception {
        String fence = "locktype='advisory' AND classid=2165 AND objid=1 AND objsubid=2"
                + " AND database=(SELECT oid FROM pg_database WHERE datname=current_database())";
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            UUID jobId = review.identity().jobId();
            var rowHeld = new CompletableFuture<Integer>();
            var releaseRow = new CountDownLatch(1);
            var executor = Executors.newVirtualThreadPerTaskExecutor();
            try {
                // The save takes the fence, then waits for this job row: an erasure then queues behind its hold.
                var rowLock = executor.submit(() -> transactions.executeWithoutResult(status -> {
                    jdbc.queryForList("SELECT id FROM review_job WHERE id=? FOR UPDATE", jobId);
                    rowHeld.complete(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    try {
                        assertThat(releaseRow.await(20, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }));
                int row = rowHeld.get(15, TimeUnit.SECONDS);
                var saving = executor.submit(() -> saveAnswers(review.identity(), request(review)));
                int save = await().atMost(8, TimeUnit.SECONDS)
                        .until(
                                () -> jdbc
                                        .queryForList(
                                                "SELECT pid FROM pg_locks WHERE " + fence
                                                        + " AND mode='ShareLock' AND granted AND ?=ANY(pg_blocking_pids(pid))",
                                                Integer.class,
                                                row)
                                        .stream()
                                        .findFirst()
                                        .orElse(-1),
                                pid -> pid > 0);
                // An erasure's exclusive wait, on this test's own session with no lock bound, as the erasure runner's.
                var erasureBackend = new CompletableFuture<Integer>();
                var erasure = executor.submit(() -> {
                    try (var connection =
                            Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
                        try (var statement = connection.createStatement()) {
                            try (var result = statement.executeQuery("SELECT pg_backend_pid()")) {
                                result.next();
                                erasureBackend.complete(result.getInt(1));
                            }
                            statement.execute("SET lock_timeout = 0");
                            statement.execute("SELECT pg_advisory_lock(2165,1)");
                            statement.execute("SELECT pg_advisory_unlock(2165,1)");
                            statement.execute("RESET lock_timeout");
                        } catch (SQLException | RuntimeException failed) {
                            // Never return a session in an unknown lock state to the pool.
                            connection.abort(Runnable::run);
                            throw failed;
                        }
                    }
                    return null;
                });
                int erasing = erasureBackend.get(15, TimeUnit.SECONDS);
                await().atMost(8, TimeUnit.SECONDS)
                        .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                        "SELECT count(*) FROM pg_locks WHERE " + fence
                                                + " AND mode='ExclusiveLock' AND NOT granted AND pid=?"
                                                + " AND ?=ANY(pg_blocking_pids(pid))",
                                        Integer.class,
                                        erasing,
                                        save))
                                > 0);
                releaseRow.countDown();
                rowLock.get(15, TimeUnit.SECONDS);
                try {
                    // The save completes: its custody read did not queue behind the erasure.
                    saving.get(15, TimeUnit.SECONDS);
                    erasure.get(15, TimeUnit.SECONDS);
                } finally {
                    // Only this test's own erasure session, if it still waits or holds.
                    if (!erasure.isDone())
                        jdbc.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, erasing);
                }
            } finally {
                releaseRow.countDown();
                executor.shutdownNow();
            }

            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.JUDGED));
        }
    }

    @Test
    void shouldSaveNothingWhenAWriterRefusesAiAfterTheCaptureWasRead() {
        var subject = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE));
        var writer = new PersonCopyIdentity("GITHUB", "https://github.com", subject, null);
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), List.of(writer))) {
            UUID jobId = review.identity().jobId();
            var copyReads = spy(context.getBean(AttemptCopyReceipts.class));

            var files = spy(context.getBean(EvidenceFileReads.class));
            var answers = answersWith(copyReads, files);
            var opened = new AtomicInteger();
            doAnswer(plan -> {
                        var index = (Supplier<?>) plan.callRealMethod();
                        return (Supplier<RecordedManifest>) () -> {
                            opened.incrementAndGet();
                            return (RecordedManifest) index.get();
                        };
                    })
                    .when(files)
                    .prepareManifest(any(), any(), any());
            doAnswer(read -> {
                        assertThat(opened).as("before the live-copy fence").hasValue(0);
                        Object checked = read.callRealMethod();
                        assertThat(opened).as("inside the live-copy fence").hasValue(1);
                        refusesAi(writer);
                        return checked;
                    })
                    .when(copyReads)
                    .readLiveCopy(argThat(job -> jobId.equals(job.getId())), any());

            assertThatThrownBy(() -> ReviewAnswerFixtures.save(answers, review.identity(), request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);

            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .hasValueSatisfying(member -> assertThat(member.getState()).isEqualTo(ReviewItemState.LISTED));
        }
    }

    @Test
    void shouldGiveFeedbackBothAnswersWhenPracticesReadTheirInputsTogether() throws Exception {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC);
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var sibling = sibling(review, "parallel-practice", DefinitionTestFixtures.definition());
            UUID jobId = review.identity().jobId();
            var copyReads = spy(context.getBean(AttemptCopyReceipts.class));
            var answers = answersWith(copyReads, context.getBean(EvidenceFileReads.class));
            var bothReading = new CyclicBarrier(2);
            doAnswer(read -> {
                        bothReading.await(15, TimeUnit.SECONDS);
                        return read.callRealMethod();
                    })
                    .when(copyReads)
                    .readLiveCopy(argThat(job -> jobId.equals(job.getId())), any());

            var first = executor.submit(() -> ReviewAnswerFixtures.save(answers, review.identity(), request(review)));
            var second = executor.submit(() -> ReviewAnswerFixtures.save(
                    answers, review.identity(), requestForPractice(review, sibling.getSlug())));
            first.get(20, TimeUnit.SECONDS);
            second.get(20, TimeUnit.SECONDS);

            assertThat(resultIds(review)).hasSize(2).doesNotHaveDuplicates();
            assertThat(workReader(review.identity()).results())
                    .extracting(AfterReview.StoredResult::id)
                    .containsExactlyInAnyOrderElementsOf(resultIds(review));
        }
    }

    /**
     * A person who wrote words of the capture refuses AI while the review runs. The next attempt captures without their
     * words and the review finishes. A practice that was saved before is not run again. Its citations came from the
     * earlier capture, so no composition reads them.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishAReviewOnANewCaptureWhenAWriterRefusesAiWhileItRuns(boolean savedBefore) {
        // The refusal stays in the database, so each case has its own writer.
        var subject = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE));
        var writer = new PersonCopyIdentity("GITHUB", "https://github.com", subject, null);
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), List.of(writer))) {
            var sibling = sibling(review, "second-practice", DefinitionTestFixtures.definition());
            if (savedBefore) saveAnswers(review.identity(), request(review));
            UUID jobId = review.identity().jobId();
            var model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 1L, review.workspaceId());
            var calls = reviewCalls();
            var call = call(review.identity());
            assertThat(calls.refusal(call, model)).isNull();

            refusesAi(writer);

            assertThat(calls.refusal(call, model)).isEqualTo(AttemptCallScope.Refusal.INPUTS_OUTDATED);
            calls.inputsOutdated(call);
            review.inputs().close();
            var job = claimAgain(jobs.findById(jobId).orElseThrow());
            jdbc.update("UPDATE review SET status='RUNNING' WHERE id=?", review.reviewId());
            assertThat(assignments.open(job))
                    .extracting(ReviewAssignmentSnapshot::practiceSlug)
                    .containsExactlyInAnyOrderElementsOf(
                            savedBefore
                                    ? List.of(sibling.getSlug())
                                    : List.of(review.practiceSlug(), sibling.getSlug()));
            assertThat(context.getBean(ScmCaptureConsent.class).admits(contributor(writer)))
                    .as("the new capture leaves their words out")
                    .isFalse();
            var identity = identity(job);
            try (var again = capture(job, review.work(), List.of(), false)) {
                jobs.saveAndFlush(job);
                assertThat(calls.refusal(call(identity), model)).isNull();
                if (!savedBefore) saveAnswers(identity, requestForPractice(review, review.practiceSlug()));
                saveAnswers(identity, requestForPractice(review, sibling.getSlug()));
                assertThat(again).isNotNull();
            }

            assertThat(admission.sealIfComplete(identity)).isTrue();

            var sealed = jobs.findById(jobId).orElseThrow();
            assertThat(resultIds(review)).hasSize(2);
            assertThat(sealed.getAdmissionAttempt()).isEqualTo(identity.attempt());
            assertThat(RuntimeJobTestData.spent(jdbc, sealed)).isOne();
        }
    }

    /** The author of a linked issue is nobody whom the review is about, so only the receipt's writers name them. */
    @Test
    void shouldSendNoCallOnceTheAuthorOfALinkedIssueRefusesAi() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
            var author = users.save(TestUserFactory.createUser(
                    nativeId, "issue-author-" + nativeId, review.work().provider()));
            transactions.executeWithoutResult(status -> {
                var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
                var issue = new Issue();
                issue.setNativeId(nativeId);
                issue.setProviderId(gitHub());
                issue.setRepository(pull.getRepository());
                issue.setNumber(21);
                issue.setTitle("Exports fail");
                issue.setBody("The export fails and nobody sees why.");
                issue.setState(Issue.State.OPEN);
                issue.setAuthor(author);
                issue.setHtmlUrl("https://github.com/" + review.repository() + "/issues/21");
                issue.setCreatedAt(Instant.now());
                issue.setUpdatedAt(Instant.now());
                pull.replaceClosingIssues(
                        Set.of(context.getBean(IssueRepository.class).save(issue)));
                pullRequests.save(pull);
            });
            review.inputs().close();
            var claimed = jobs.findById(review.identity().jobId()).orElseThrow();
            reapLost(claimed);
            var job = claimAgain(claimed);
            transactions.executeWithoutResult(
                    _ -> assertThat(reviewStart.start(job.getWorkspaceId(), job.getReviewId()))
                            .isTrue());
            var model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 1L, review.workspaceId());

            try (var inputs = capture(job, review.work(), List.of(), false, () -> {
                var request = new CaptureRequest(
                        review.reviewId(),
                        job.getId(),
                        job.getAttempt(),
                        Set.of(LinkedWorkItemContentSource.KIND),
                        ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE,
                        3);
                var linked = itemSource
                        .capture(itemSource.pin(review.item(), null), request)
                        .files();
                assertThat(new String(
                                Objects.requireNonNull(linked.get("context/linked_work_items/21.md")),
                                StandardCharsets.UTF_8))
                        .contains("nobody sees why");
                return linked;
            })) {
                assertThat(inputs).isNotNull();
                assertThat(reviewCalls().refusal(call(identity(job)), model)).isNull();

                refusesAi(new PersonCopyIdentity("GITHUB", "https://github.com", Long.toString(nativeId), null));

                assertThat(reviewCalls().refusal(call(identity(job)), model))
                        .isEqualTo(AttemptCallScope.Refusal.INPUTS_OUTDATED);
            }
        }
    }

    /** What Reviews answer the model gateway before each call, with every other rule permitting it. */
    private AttemptCallScope reviewCalls() {
        var policy = mock(ReviewMemberAiPolicy.class);
        SandboxReviewClaims.answering(policy, true);
        var routes = mock(RunModelRoutes.class);
        when(routes.kindOf(anyLong(), any())).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
        return ReviewCallFixtures.calls(
                jobs,
                SandboxReviewClaims.permission(context, policy, context.getBean(ReviewJobAssignments.class)),
                routes,
                mock(ReviewJobLifecycleService.class),
                context.getBean(AttemptCopyReceipts.class),
                reviewRuns,
                Objects.requireNonNull(transactions.getTransactionManager()));
    }

    private static CallAttempt call(ResultAdmissionService.AdmissionIdentity identity) {
        return new CallAttempt(
                CallSource.REVIEW, identity.jobId(), identity.attempt(), identity.runId(), identity.workspaceId());
    }

    /** The first result of {@link #request(ClaimedReview)} for another practice, as this attempt sends it. */
    private List<PracticeAnswer> requestForPractice(ClaimedReview review, String practiceSlug) {
        var sent = request(review).getFirst();
        return ReviewAnswerFixtures.answers(List.of(sent.forPractice(practiceSlug)), List.of());
    }

    private ScmCaptureConsent.Contributor contributor(PersonCopyIdentity person) {
        return new ScmCaptureConsent.Contributor(new PersonIdentity(gitHub(), person.subject(), null), person);
    }

    private long gitHub() {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow()
                .getId());
    }

    private void refusesAi(PersonCopyIdentity person) {
        var account = new Account("Writer");
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        var link = new Identity();
        link.setAccount(context.getBean(AccountRepository.class).saveAndFlush(account));
        link.setProviderId(gitHub());
        link.setProviderUserKey(person.subject());
        identities.saveAndFlush(link);
    }

    /** The practice stays owed whatever stopped the run, and the review says what that was. */
    @ParameterizedTest
    @CsvSource({"DEADLINE, DEADLINE", "EXECUTION_INCOMPLETE, EXECUTION_INCOMPLETE"})
    void shouldNameWhatStoppedTheReviewWhenAPracticeNeverFinished(ReviewStopReason stop, String named) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "unfinished-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            assignToCapturedWork(review, sibling);
            saveAnswers(review.identity(), request(review));

            admission.finishInterrupted(review.identity(), stop);
            RuntimeJobTestData.updateJobs(
                    jdbc,
                    "UPDATE review_job SET status='COMPLETED',completed_at=now() WHERE workspace_id=? AND id=?",
                    review.workspaceId(),
                    review.identity().jobId());

            await().untilAsserted(() -> {
                ScheduledLocks.free(jdbc, ReviewJobCompletionService.class, "tick");
                completion.tick();
                assertThat(jdbc.queryForObject(
                                "SELECT status||'/'||stop_reason FROM review WHERE workspace_id=? AND id=?",
                                String.class,
                                review.workspaceId(),
                                review.reviewId()))
                        .isEqualTo("PARTIAL/" + named);
            });
            assertThat(jdbc.queryForObject(
                            "SELECT state||'/'||reason FROM review_item WHERE workspace_id=? AND review_id=?"
                                    + " AND practice_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId(),
                            sibling.getId()))
                    .isEqualTo("WITHHELD/NOT_RUN");
            assertThat(resultIds(review)).hasSize(1);
        }
    }

    @Test
    void shouldWithholdAPracticeThatFailedWhileItsAttemptRunsAndJudgeItsSibling() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "judged-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            assignToCapturedWork(review, sibling);
            var identity = review.identity();
            assertThat(jobs.findById(identity.jobId()).orElseThrow().getStatus())
                    .isEqualTo(ReviewJobStatus.RUNNING);
            var sent = request(review).getFirst();

            // The runner stages each practice as it ends, while its attempt still runs: here a script that failed
            // to load, then a sibling with a result.
            saveAnswers(
                    identity,
                    ReviewAnswerFixtures.answers(
                            List.of(),
                            List.of(ReviewAnswerFixtures.failure(
                                    review.identity(), review.practiceSlug(), ReviewStopReason.EXECUTION_FAILED))));
            saveAnswers(
                    identity, ReviewAnswerFixtures.answers(List.of(sent.forPractice(sibling.getSlug())), List.of()));
            assertThat(admission.sealIfComplete(identity)).isTrue();
            assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .singleElement()
                    .satisfies(value -> assertThat(value.getPracticeId()).isEqualTo(sibling.getId()));
            assertThat(jdbc.queryForObject(
                            "SELECT state || '/' || reason FROM review_item WHERE workspace_id=? AND review_id=? AND"
                                    + " practice_id=?",
                            String.class,
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId()))
                    .isEqualTo("WITHHELD/WORKFLOW_FAILED");
            assertThat(resultIds(review)).hasSize(1);
        }
    }

    @Test
    void shouldSaveNoResultOnceTheDeveloperRefusesAi() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", review.developerId());
            assertThatThrownBy(() -> saveAnswers(review.identity(), request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(resultIds(review)).isEmpty();
        }
    }

    @Test
    void shouldEndAnObservationWhenTheWorkMovesBeforeItIsSaved() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
            pull.setHeadRefOid("d".repeat(40));
            pullRequests.saveAndFlush(pull);
            saveAnswers(review.identity(), request(review));
            assertThat(admission.sealIfComplete(review.identity())).isTrue();
            assertThat(results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .singleElement()
                    .satisfies(value -> {
                        assertThat(value.getEndedAt()).isNotNull();
                        assertThat(value.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
                    });
        }
    }

    @Test
    void shouldNotRecreateAnErasedMembershipDuringTheSave() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            jdbc.update(
                    "DELETE FROM review_item WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?",
                    review.workspaceId(),
                    review.reviewId(),
                    review.practiceId(),
                    review.item().itemId());
            assertThatThrownBy(() -> saveAnswers(review.identity(), request(review)))
                    .isInstanceOf(JobPreparationException.class);
            assertThat(resultIds(review)).isEmpty();
            assertThat(reviewItems.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                            review.workspaceId(),
                            review.reviewId(),
                            review.practiceId(),
                            review.item().itemId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldRefuseLateStagingAndSealingAfterTheAttemptLeaseExpires() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
            assertThatThrownBy(() -> saveAnswers(review.identity(), request(review)))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThatThrownBy(() -> admission.sealIfComplete(review.identity()))
                    .isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
            assertThat(resultIds(review)).isEmpty();
        }
    }

    /** The attempt's holder stopped renewing its run, and the reaper takes it back. */
    private void reapLost(ReviewJob job) {
        RuntimeJobTestData.leaseUntil(jdbc, job, Instant.now().minusSeconds(1));
        reaper.reap();
    }

    /** Claims the requeued job again, as the next claim of its run does. */
    private ReviewJob claimAgain(ReviewJob job) {
        var queued = jobs.findById(job.getId()).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        ReviewJobFixtures.withStatus(queued, ReviewJobStatus.RUNNING);
        return RuntimeJobTestData.save(transactions, jdbc, jobs, queued);
    }

    @Test
    void shouldLinkTwoPracticesToOneFailedWorkflowOfTheirAttempt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            var sibling = sibling(review, "shared-failure", DefinitionTestFixtures.definition());
            var identity = review.identity();
            var failed = ReviewAnswerFixtures.failure(
                    identity, review.practiceSlug(), ReviewStopReason.WORKFLOW_FAILED, sibling.getSlug());
            var step = failed.end().failedStepId();
            var owner = PostgreSQLTestContainer.ownerJdbc();
            owner.update("UPDATE review_step SET lease_epoch=lease_epoch+1 WHERE id=?", step);
            assertThatThrownBy(() -> saveAnswers(identity, List.of(failed))).isInstanceOf(JobDeliveryException.class);
            owner.update("UPDATE review_step SET lease_epoch=lease_epoch-1 WHERE id=?", step);
            var copy = owner.queryForObject("SELECT evidence_copy_id FROM review_step WHERE id=?", UUID.class, step);
            owner.update("UPDATE review_step SET evidence_copy_id=? WHERE id=?", UUID.randomUUID(), step);
            assertThatThrownBy(() -> saveAnswers(identity, List.of(failed))).isInstanceOf(JobDeliveryException.class);
            owner.update("UPDATE review_step SET evidence_copy_id=? WHERE id=?", copy, step);
            saveAnswers(identity, List.of(failed, failed.forPractice(sibling.getSlug())));
            assertThat(owner.queryForList("""
                    SELECT failed_step_id FROM review_item WHERE workspace_id=? AND review_id=? AND reason='WORKFLOW_FAILED'
                    """, UUID.class, review.workspaceId(), review.reviewId()))
                    .containsExactly(step, step);
        }
    }

    @Test
    void shouldWithholdThePreparedObservationAsWorkCopyOffWhenTheWorkspaceTurnedTheCopyOffBeforeTheSend() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            writeFeedback(review);
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            PracticeSettingsFixtures.workCopyOff(review.workspaceId());

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.WORK_COPY_OFF);
                        assertThat(row.getDeliveredAt()).isNull();
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getWriteStartedAt()).isNull();
                        assertThat(copy.getExternalRef()).isNull();
                    });
            // The refusal is the only reason on the review's pieces: never missing evidence, never a capture failure.
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(
                            review.workspaceId(), review.reviewId()))
                    .extracting(Feedback::getStopReason)
                    .containsOnly(FeedbackStopReason.WORK_COPY_OFF);
        }
    }

    @Test
    void shouldCarryPeopleFromEarlierFeedbackIntoTheNewFeedbackCopyRecord() {
        var thirdPerson = new PersonCopyIdentity(
                "GITHUB",
                "https://github.com",
                Long.toString(ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE)),
                null);
        try (var earlier =
                claimedReview(FeedbackMode.AUTOMATIC, DefinitionTestFixtures.definition(), List.of(thirdPerson))) {
            writeFeedback(earlier);
            ActionTestSupport.drain(executor, jdbc);
            var oldFeedback = FeedbackIds.onWork(earlier.workspaceId(), earlier.reviewId(), earlier.developerId());
            assertThat(feedback.findByIdAndWorkspaceId(oldFeedback, earlier.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED));
            assertThat(copiedIdentities
                            .recorded(earlier.workspaceId(), List.of(oldFeedback))
                            .get(oldFeedback))
                    .contains(thirdPerson);

            try (var later = claim(earlier.work(), List.of(), false)) {
                var attempt = later.identity();
                var original = request(later).getFirst();
                var result = original.result().deepCopy();
                var cite = (ObjectNode)
                        result.path("problems").get(0).path("evidence").get(0);
                cite.put("quote", "# Retry the invoice export").put("line", 1);
                saveAnswers(attempt, List.of(original.withResult(result)));

                var reader = workReader(attempt);
                assertThat(reader.said()).extracting(AfterReview.Said::text).contains(SUMMARY);
                assertThat(Objects.requireNonNull(custody.findEach(later.workspaceId(), List.of(attempt.jobId()))
                                        .get(attempt.jobId()))
                                .copiedIdentities())
                        .doesNotContain(thirdPerson);
                var answer = mapper.valueToTree(new AfterReview.WorkText(
                        "Describe the expected state after a retry.",
                        List.of(reader.results().getFirst().id()),
                        List.of()));
                feedbackWriter.check(attempt.feedback(), reader.id(), answer, () -> {});
                feedbackWriter.store(
                        attempt.feedback(),
                        () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(reader.id(), answer))),
                        (id, value) -> reader.id().equals(id) && answer.equals(value),
                        id -> null,
                        () -> {});

                var newFeedback = FeedbackIds.onWork(later.workspaceId(), later.reviewId(), later.developerId());
                assertThat(copiedIdentities
                                .recorded(later.workspaceId(), List.of(newFeedback))
                                .get(newFeedback))
                        .contains(thirdPerson);
            }
        }
    }

    @Test
    void shouldRefuseAFeedbackBasisFromAnotherWorkspace() {
        try (var own = claimedReview(FeedbackMode.AUTOMATIC);
                var other = claimedReview(FeedbackMode.AUTOMATIC)) {
            saveAnswers(own.identity(), request(own));
            saveAnswers(other.identity(), request(other));
            var reader = workReader(own.identity());
            var outside = resultIds(other).getFirst();
            var foreignAnswer = mapper.valueToTree(new AfterReview.WorkText(SUMMARY, List.of(outside), List.of()));
            assertThatThrownBy(
                            () -> feedbackWriter.check(own.identity().feedback(), reader.id(), foreignAnswer, () -> {}))
                    .isInstanceOf(JobDeliveryException.class)
                    .hasMessage("Choose results from this reader.");

            var ownAnswer = mapper.valueToTree(new AfterReview.WorkText(
                    SUMMARY, List.of(reader.results().getFirst().id()), List.of()));
            feedbackWriter.check(own.identity().feedback(), reader.id(), ownAnswer, () -> {});
            assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(own.workspaceId(), own.reviewId()))
                    .isEmpty();
        }
    }

    @Test
    void shouldWithholdThePreparedObservationWithoutPostingWhenThePullRequestMovedBeforeTheSend() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            writeFeedback(review);
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            var pull = pullRequests.findById(review.pullRequestId()).orElseThrow();
            // Pinning the stored version fails before the provider can confirm a moved head.
            pull.setHeadRefOid("d".repeat(40));
            pullRequests.saveAndFlush(pull);

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
                        assertThat(row.getDeliveredAt()).isNull();
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
                        assertThat(copy.getWriteStartedAt()).isNull();
                        assertThat(copy.getExternalRef()).isNull();
                    });
            assertThat(sendQueue.current(review.workspaceId(), feedbackId))
                    .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.DONE));
        }
    }

    @Test
    void shouldWithholdWithoutPostingWhenGitHubHasAPushThatThisServerHasNotSeen() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            writeFeedback(review);
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            // The push event is still in the inbox, or was lost in a restart: only GitHub has the new head.
            github.head(review.repository(), review.pullRequestNumber(), "d".repeat(40));

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> {
                        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
                        assertThat(row.getStopReason()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                        assertThat(copy.getWriteStartedAt()).isNull();
                    });
        }
    }

    @Test
    void shouldWriteNothingAndTryAgainLaterWhileGitHubCannotSayWhereThePullRequestIs() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            writeFeedback(review);
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            github.head(review.repository(), review.pullRequestNumber(), null);

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED);
                        assertThat(copy.getWriteStartedAt()).isNull();
                    });
            assertThat(sendQueue.current(review.workspaceId(), feedbackId))
                    .hasValueSatisfying(send -> assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING));
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.READY));

            github.head(review.repository(), review.pullRequestNumber(), "a".repeat(40));
            jdbc.update("""
                    UPDATE agent_action SET next_attempt_at = now() - interval '1 second'
                    WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND state = 'ADMITTED'
                    """, review.workspaceId(), "feedback:" + feedbackId + ":");
            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .hasSize(1);
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED));
        }
    }

    @Test
    void shouldFailWithoutWritingWhenGitHubNeverSaysWhereThePullRequestIsAndDeliverOnAnAdminRetry() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC)) {
            writeFeedback(review);
            var feedbackId = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            github.head(review.repository(), review.pullRequestNumber(), null);
            jdbc.update("""
                    UPDATE agent_action SET attempts = max_attempts - 1
                    WHERE workspace_id = ? AND starts_with(idempotency_key, ?)
                    """, review.workspaceId(), "feedback:" + feedbackId + ":");

            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .isEmpty();
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.FAILED));
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(review.workspaceId(), feedbackId))
                    .singleElement()
                    .satisfies(copy -> assertThat(copy.getWriteStartedAt()).isNull());

            github.head(review.repository(), review.pullRequestNumber(), "a".repeat(40));
            feedbackStore.retry(review.workspaceId(), feedbackId, review.developerId());
            ActionTestSupport.drain(executor, jdbc);

            assertThat(github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber())))
                    .hasSize(1);
            assertThat(feedback.findByIdAndWorkspaceId(feedbackId, review.workspaceId()))
                    .hasValueSatisfying(row -> assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED));
        }
    }

    private static ResultAdmissionService.AdmissionIdentity identity(ReviewJob job) {
        return new ResultAdmissionService.AdmissionIdentity(
                job.getId(), job.getWorkspaceId(), job.getAttempt(), job.getRunId());
    }

    private ClaimedReview claimedReview(FeedbackMode mode) {
        return claimedReview(mode, DefinitionTestFixtures.definition());
    }

    private ClaimedReview claimedReview(FeedbackMode mode, PracticeDefinition definition) {
        return claimedReview(mode, definition, List.of(), false);
    }

    /** A claimed review whose capture also copied {@code alsoCopied}, besides the author. */
    private ClaimedReview claimedReview(
            FeedbackMode mode, PracticeDefinition definition, List<PersonCopyIdentity> alsoCopied) {
        return claimedReview(mode, definition, alsoCopied, false);
    }

    private ClaimedReview claimedReview(
            FeedbackMode mode,
            PracticeDefinition definition,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout) {
        var scenario = data.scenario(definition);
        var workspace = scenario.workspace();
        // A workspace with no stored default posts no work copy, and an override cannot widen that, so the
        // scenario stores an Automatic default with work copies on and lets the practice override pick the mode.
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 0);
        jdbc.update(
                "UPDATE practice SET feedback_mode=? WHERE workspace_id=? AND id=?",
                mode.name(),
                workspace.getId(),
                scenario.practice().getId());

        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long authorNativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        User author = linkGitHubUser(scenario.account(), provider, "author", authorNativeId);
        long installation = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        // A token connection: the provider reads its stored token instead of minting one from GitHub.
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setCredentials(new BearerToken("contract-token-" + installation, null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var now = Instant.now();
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("work-" + installation);
        repository.setNameWithOwner("delivery-contract/work-" + installation);
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository = repositories.saveAndFlush(repository);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId());
        monitors.saveAndFlush(monitor);
        var parent = new Item();
        parent.setWorkspaceId(workspace.getId());
        parent.setKind(ScmItemEvents.REPOSITORY);
        parent.setSourceId(repository.getId());
        parent.setCreatedAt(now);
        parent = items.saveAndFlush(parent);
        return claimPull(scenario, repository, parent, author, authorNativeId, provider, 17, alsoCopied, withCheckout);
    }

    private User linkGitHubUser(Account account, IdentityProvider provider, String role, long nativeId) {
        var user = users.save(TestUserFactory.createUser(nativeId, role + "-" + nativeId, provider));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(nativeId));
        identities.saveAndFlush(identity);
        return user;
    }

    private ClaimedReview claimPull(
            ReviewIntegrationData.Scenario scenario,
            Repository repository,
            Item parent,
            User author,
            long authorNativeId,
            IdentityProvider provider,
            int number,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout) {
        var workspace = scenario.workspace();
        var now = Instant.now();
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(provider.getId()));
        pull.setRepository(repository);
        pull.setNumber(number);
        pull.setTitle("Retry the invoice export");
        pull.setBody(QUOTE);
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + number);
        pull.setCreatedAt(now);
        pull.setUpdatedAt(now);
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("export-retry");
        pull.setBaseRefName("main");
        pull = pullRequests.saveAndFlush(pull);
        github.head(repository.getNameWithOwner(), pull.getNumber(), pull.getHeadRefOid());
        var pullItem = new Item();
        pullItem.setWorkspaceId(workspace.getId());
        pullItem.setKind(ScmItemEvents.PULL_REQUEST);
        pullItem.setParentId(parent.getId());
        pullItem.setSourceId(pull.getId());
        pullItem.setCreatedAt(now);
        pullItem = items.saveAndFlush(pullItem);
        var item = new ItemRef(
                workspace.getId(),
                pullItem.getId(),
                pullItem.getKind(),
                pullItem.getSourceId(),
                pullItem.getParentId(),
                null);
        var reviewed = new ReviewIntegrationData.Scenario(workspace, scenario.account(), scenario.practice(), pullItem);
        return claim(
                new ClaimedWork(
                        reviewed,
                        item,
                        provider,
                        authorNativeId,
                        Objects.requireNonNull(pull.getId()),
                        repository.getNameWithOwner(),
                        pull.getNumber()),
                alsoCopied,
                withCheckout);
    }

    /** A new review of the work, claimed with its own job and capture, as another review of the same item is. */
    private ClaimedReview claim(ClaimedWork work, List<PersonCopyIdentity> alsoCopied, boolean withCheckout) {
        var now = Instant.now();
        var reviewed = work.reviewed();
        var workspace = reviewed.workspace();
        var item = work.item();
        var version = itemSource.currentVersion(item).orElseThrow();
        long developerId = Objects.requireNonNull(reviewed.account().getId());
        var pending = admissions.pending(reviewed, now, developerId, version.value());
        jdbc.update(
                "UPDATE review SET base_version=? WHERE workspace_id=? AND id=?",
                version.baseVersion(),
                workspace.getId(),
                pending.review().getId());
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var inputs = capture(job, work, alsoCopied, withCheckout);
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://model.example",
                                "contract-model",
                                null,
                                null,
                                null,
                                null,
                                DataHandlingTier.UNDECLARED,
                                null,
                                null,
                                false),
                        200_000,
                        4_000,
                        600)
                .toJson(mapper));
        jobs.saveAndFlush(job);
        return new ClaimedReview(
                new ResultAdmissionService.AdmissionIdentity(job.getId(), workspace.getId(), 0, job.getRunId()),
                pending.review().getId(),
                reviewed.practice().getId(),
                reviewed.practice().getSlug(),
                item,
                version.value(),
                developerId,
                work.pullRequestId(),
                work.repository(),
                work.pullRequestNumber(),
                inputs,
                pending,
                work);
    }

    /** Captures the work for the job's attempt, with the words of its author and of {@code alsoCopied}. */
    private PreparedJobInputs capture(
            ReviewJob job, ClaimedWork work, List<PersonCopyIdentity> alsoCopied, boolean withCheckout) {
        return capture(job, work, alsoCopied, withCheckout, Map::of);
    }

    /** @param alsoRead what an application source reads while this capture records whose words it copies */
    private PreparedJobInputs capture(
            ReviewJob job,
            ClaimedWork work,
            List<PersonCopyIdentity> alsoCopied,
            boolean withCheckout,
            Supplier<Map<String, byte[]>> alsoRead) {
        byte[] record = ("# Retry the invoice export\n\n" + QUOTE + "\n").getBytes(StandardCharsets.UTF_8);
        UUID copy = files.beginPersonCapture(job);
        recorder.recordWriter(new PersonCopyIdentity(
                "GITHUB", work.provider().getServerUrl(), Long.toString(work.authorNativeId()), null));
        alsoCopied.forEach(recorder::recordWriter);
        var captured = capture(record);
        var capturedFiles = new TreeMap<String, byte[]>();
        capturedFiles.put(RECORD, record);
        capturedFiles.putAll(alsoRead.get());
        if (withCheckout) addRepositoryCapture(captured, capturedFiles);
        capturedFiles.put(SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(captured.path("manifest")));
        admissions.captured(job, copy);
        var inputs = files.prepare(job, new PreparedEvidence(capturedFiles, null), null);
        job.setCapture(EvidenceSnapshotFixtures.jobCapture(captured));
        return inputs;
    }

    /** The work that a claimed review reviews, so that a later review can claim the same work. */
    private record ClaimedWork(
            ReviewIntegrationData.Scenario reviewed,
            ItemRef item,
            IdentityProvider provider,
            long authorNativeId,
            long pullRequestId,
            String repository,
            int pullRequestNumber) {}

    /* What the worker's capture recorded: the pull request record, staged and citable as one text. */
    private ObjectNode capture(byte[] record) {
        String sha256 = ProvenanceDigest.sha256Hex(record);
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, sha256).put("bytes", record.length);
        capture.withObject("manifest")
                .withArray("citableTexts")
                .addObject()
                .put("source", "scm.pull-request.core")
                .put("path", RECORD)
                .put("side", "NEW")
                .putNull("commit")
                .put("stagedPath", RECORD)
                .put("sha256", sha256);
        return capture;
    }

    private void addRepositoryCapture(ObjectNode capture, Map<String, byte[]> files) {
        String head = "a".repeat(40);
        String base = "b".repeat(40);
        var source = EvidenceSnapshotFixtures.availableSource(capture, TREE_SOURCE, head + ":" + base);
        EvidenceSnapshotFixtures.file(capture, source, TREE_HEAD, "0".repeat(64));
        EvidenceSnapshotFixtures.file(
                capture, source, SandboxLayout.REPO_MOUNT_RELATIVE + ".git/hephaestus-captured-refs", "1".repeat(64));
        byte[] change = mapper.writeValueAsBytes(mapper.createObjectNode()
                .put("base_sha", base)
                .put("head_sha", head)
                .put("diff", """
                    diff --git a/%1$s b/%1$s
                    new file mode 100644
                    --- /dev/null
                    +++ b/%1$s
                    @@ -0,0 +1,2 @@
                    +Export handler
                    +%2$s
                    """.formatted(TREE_FILE, QUOTE)));
        var diff = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.diff", base + ":" + head);
        EvidenceSnapshotFixtures.file(capture, diff, CHANGE_RECORD, ProvenanceDigest.sha256Hex(change))
                .put("bytes", change.length);
        files.put(CHANGE_RECORD, change);
        var texts = capture.withObject("manifest").withArray("citableTexts");
        Map.of(TREE_FILE, "Export handler\n" + QUOTE + "\n", UNCITED_FILE, "Uncited checkout text\n")
                .forEach((path, text) -> {
                    var stagedPath = SandboxLayout.REPO_MOUNT_RELATIVE + path;
                    var bytes = text.getBytes(StandardCharsets.UTF_8);
                    files.put(stagedPath, bytes);
                    texts.addObject()
                            .put("source", TREE_SOURCE)
                            .put("path", path)
                            .put("side", "NEW")
                            .put("commit", head)
                            .put("stagedPath", stagedPath)
                            .put("sha256", ProvenanceDigest.sha256Hex(bytes));
                });
    }

    /** A second practice of the same review whose feedback is sent automatically. */
    private Practice sibling(ClaimedReview review, String slug, PracticeDefinition definition) {
        var scenario = review.pending().scenario();
        var sibling = versions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                scenario.item().getKind(),
                definition,
                null,
                1,
                review.developerId()));
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                sibling.getId());
        assignToCapturedWork(review, sibling);
        return sibling;
    }

    private void assignToCapturedWork(ClaimedReview review, Practice practice) {
        admissions.assigned(review.pending(), practice);
        var practices = context.getBean(ReviewPracticeRepository.class);
        var original = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(review.workspaceId(), review.reviewId(), review.practiceId())
                .orElseThrow();
        var added = practices
                .findByWorkspaceIdAndReviewIdAndPracticeId(review.workspaceId(), review.reviewId(), practice.getId())
                .orElseThrow();
        added.setCaptureDecision(original.getCaptureDecision());
        practices.saveAndFlush(added);
        recordCaptureOfOpenPractices(review);
    }

    private void recordCaptureOfOpenPractices(ClaimedReview review) {
        var job = jobs.findById(review.identity().jobId()).orElseThrow();
        admissions.captured(job, Objects.requireNonNull(job.getEvidenceCopyId()));
    }

    private List<PracticeAnswer> request(ClaimedReview review) {
        return request(review, "The export handler drops the failure cause");
    }

    private List<PracticeAnswer> request(ClaimedReview review, String summary) {
        var candidate = mapper.readTree("""
            {"outcome":"NOT_MET","summary":"%s",
             "explanation":"The pull request says its new export handler returns without the failure cause, so an operator cannot trace a failed export.",
             "citations":[],
             "problems":[{"key":"failure-cause-dropped","severity":"MAJOR","summary":"The failure cause is dropped",
               "explanation":"The new handler catches the export failure and returns without it.",
               "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%s","path":"%s",
                 "startLine":3,"endLine":3,"quote":"%s"}],
               "basis":{"type":"introduced","head":0,"explanation":"This pull request adds the handler."},
               "nextStep":"Rethrow the failure with its cause, or record the export as failed."}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(summary, RECORD, RECORD, QUOTE));
        return ReviewAnswerFixtures.answers(
                List.of(ReviewAnswerFixtures.result(review.practiceSlug(), candidate, review.developerId())),
                List.of());
    }

    /* One summary on the work, composed from the public history named by publicationContext. */
    private List<UUID> resultIds(ClaimedReview review) {
        return results
                .findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(review.workspaceId(), review.reviewId())
                .stream()
                .map(Result::getId)
                .toList();
    }

    private void silence(boolean engaged) {
        SilentModeRows.set(jdbc, engaged);
    }

    private record ClaimedReview(
            ResultAdmissionService.AdmissionIdentity identity,
            UUID reviewId,
            long practiceId,
            String practiceSlug,
            ItemRef item,
            String itemVersion,
            long developerId,
            long pullRequestId,
            String repository,
            int pullRequestNumber,
            PreparedJobInputs inputs,
            ReviewAdmissionData.Pending pending,
            ClaimedWork work)
            implements AutoCloseable {
        long workspaceId() {
            return identity.workspaceId();
        }

        @Override
        public void close() {
            inputs.close();
        }
    }

    private ReviewAnswers answersWith(AttemptCopyReceipts copyReads, EvidenceFileReads files) {
        var saving = new AnswerAdmission(
                jobs,
                assignments,
                copyReads,
                mapper,
                context.getBean(PlatformTransactionManager.class),
                context.getBean(ReviewWriteGuard.class),
                context.getBean(ReviewCompletion.class),
                admission);
        return new ReviewAnswers(
                List.copyOf(context.getBeansOfType(CitationVerifier.class).values()),
                context.getBean(ClasspathSourceCatalogRegistry.class),
                mapper,
                saving,
                admission,
                assignments,
                files,
                context.getBean(Validator.class));
    }

    @Autowired
    private ReviewAnswers workflowAnswers;

    @Autowired
    private AfterReview feedbackWriter;

    @Test
    void shouldKeepWrittenWorkFeedbackWhenAnotherReaderFails() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC)) {
            saveAnswers(earlier.identity(), request(earlier));
            assertThat(admission.sealIfComplete(earlier.identity())).isTrue();
            var prior = earlier.work();
            var repository =
                    repositories.findByNameWithOwner(prior.repository()).orElseThrow();
            var parent = items.findById(Objects.requireNonNull(earlier.item().parentId()))
                    .orElseThrow();
            var author = users.findByNativeIdAndProviderId(
                            prior.authorNativeId(),
                            Objects.requireNonNull(prior.provider().getId()))
                    .orElseThrow();
            try (var current = claimPull(
                    prior.reviewed(),
                    repository,
                    parent,
                    author,
                    prior.authorNativeId(),
                    prior.provider(),
                    18,
                    List.of(),
                    false)) {
                var attempt = current.identity();
                saveAnswers(attempt, request(current));
                var plan = feedbackWriter.readers(attempt.feedback(), () -> {});
                assertThat(plan)
                        .extracting(AfterReview.Reader::place)
                        .containsExactlyInAnyOrder(AfterReview.Place.WORK, AfterReview.Place.PAGE);
                var work = plan.stream()
                        .filter(reader -> reader.place() == AfterReview.Place.WORK)
                        .findFirst()
                        .orElseThrow();
                var page = plan.stream()
                        .filter(reader -> reader.place() == AfterReview.Place.PAGE)
                        .findFirst()
                        .orElseThrow();
                var workAnswer = mapper.valueToTree(new AfterReview.WorkText(
                        SUMMARY, List.of(work.results().getFirst().id()), List.of()));
                var copiedQuote = mapper.valueToTree(new AfterReview.PageCards(List.of(new AfterReview.Card(
                        current.practiceSlug(),
                        "Trace failures",
                        QUOTE,
                        null,
                        List.of(page.results().getFirst().id())))));
                assertThatThrownBy(() -> feedbackWriter.check(attempt.feedback(), page.id(), copiedQuote, () -> {}))
                        .hasMessageContaining("without copying a quote");
                feedbackWriter.check(attempt.feedback(), work.id(), workAnswer, () -> {});
                feedbackWriter.store(
                        attempt.feedback(),
                        () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(work.id(), workAnswer))),
                        (reader, answer) -> reader.equals(work.id()) && answer.equals(workAnswer),
                        id -> page.id().equals(id) ? "TIME" : null,
                        () -> {});

                var saved = Objects.requireNonNull(
                                jobs.findById(attempt.jobId()).orElseThrow().getCapture())
                        .path("feedbackOutcomes");
                assertThat(saved.path(work.id().toString()).path("outcome").asString())
                        .isEqualTo("WRITTEN");
                assertThat(saved.path(page.id().toString()).path("outcome").asString())
                        .isEqualTo("FAILED");
                assertThat(saved.path(page.id().toString()).path("reason").asString())
                        .isEqualTo("TIME");
                assertThat(Objects.requireNonNull(jobs.findById(attempt.jobId())
                                        .orElseThrow()
                                        .getCapture())
                                .has("feedbackReaders"))
                        .isFalse();
                assertThat(jdbc.queryForList(
                                "SELECT body FROM feedback WHERE workspace_id=? AND review_id=?",
                                String.class,
                                current.workspaceId(),
                                current.reviewId()))
                        .containsExactly(SUMMARY);
                assertThat(admission.sealIfComplete(attempt)).isTrue();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldBindEachEarlierOccurrenceAndRecheckItBeforeWritingAPrivateCard(boolean losesAuthority) {
        try (var first = claimedReview(FeedbackMode.AUTOMATIC);
                var second = otherWork(first, 18);
                var current = otherWork(first, 19)) {
            saveAnswers(first.identity(), request(first));
            assertThat(admission.sealIfComplete(first.identity())).isTrue();
            saveAnswers(second.identity(), request(second));
            assertThat(admission.sealIfComplete(second.identity())).isTrue();
            saveAnswers(current.identity(), request(current));
            var attempt = current.identity().feedback();
            var plan = feedbackWriter.readers(attempt, () -> {});
            var page = plan.stream()
                    .filter(reader -> reader.place() == AfterReview.Place.PAGE)
                    .findFirst()
                    .orElseThrow();
            var work = plan.stream()
                    .filter(reader -> reader.place() == AfterReview.Place.WORK)
                    .findFirst()
                    .orElseThrow();
            var oldId = resultIds(first).getFirst();
            var newerId = resultIds(second).getFirst();
            var currentId = resultIds(current).getFirst();
            assertThat(work.earlier()).isNull();
            assertThat(page.results()).extracting(AfterReview.StoredResult::id).containsExactly(currentId);
            assertThat(page.earlier()).extracting(AfterReview.EarlierResult::id).containsExactly(newerId, oldId);
            assertThat(page.earlier()).allSatisfy(earlier -> {
                assertThat(earlier.practice()).isEqualTo(current.practiceSlug());
                assertThat(earlier.work()).isNotBlank();
                assertThat(earlier.problems().getFirst().evidence().getFirst().quote())
                        .isEqualTo(QUOTE);
            });

            var answer = mapper.valueToTree(new AfterReview.PageCards(List.of(new AfterReview.Card(
                    current.practiceSlug(),
                    "Trace failed exports",
                    "Both the new export and the earlier changes lose the cause of failures.",
                    "Preserve the cause when a handler reports an error.",
                    List.of(currentId)))));
            feedbackWriter.check(attempt, page.id(), answer, () -> {});
            var workAnswer = mapper.valueToTree(new AfterReview.WorkText(SUMMARY, List.of(currentId), List.of()));
            feedbackWriter.check(attempt, work.id(), workAnswer, () -> {});

            if (losesAuthority) {
                jdbc.update(
                        "UPDATE result SET ended_at=clock_timestamp(),end_reason='WORK_CHANGED' WHERE id=? AND workspace_id=?",
                        oldId,
                        current.workspaceId());
            }
            feedbackWriter.store(
                    attempt,
                    () -> new AfterReview.Pieces(List.of(
                            new AfterReview.Piece(page.id(), answer), new AfterReview.Piece(work.id(), workAnswer))),
                    (id, value) -> (id.equals(page.id()) && value.equals(answer))
                            || (id.equals(work.id()) && value.equals(workAnswer)),
                    ignored -> null,
                    () -> {});

            var id = FeedbackIds.practicePage(
                    current.workspaceId(), current.reviewId(), current.developerId(), currentId);
            if (losesAuthority) {
                var job = jobs.findById(attempt.jobId()).orElseThrow();
                assertThat(Objects.requireNonNull(job.getCapture())
                                .path("feedbackOutcomes")
                                .path(page.id().toString())
                                .path("reason")
                                .asString())
                        .isEqualTo("EARLIER_RESULTS_UNAVAILABLE");
                assertThat(Objects.requireNonNull(job.getCapture()).has("feedbackReaders"))
                        .isFalse();
                assertThat(feedback.findByIdAndWorkspaceId(id, current.workspaceId()))
                        .isEmpty();
                assertThat(admission.sealIfComplete(current.identity())).isTrue();
                ActionTestSupport.drain(executor, jdbc);
                assertThat(github.threads()
                                .on(ScriptedGitHub.pullRequest(current.repository(), current.pullRequestNumber())))
                        .hasSize(1);
                return;
            }

            assertThat(feedback.findByIdAndWorkspaceId(id, current.workspaceId()))
                    .isPresent();
            assertThat(jdbc.queryForList(
                            "SELECT result_id FROM text_source WHERE workspace_id=? AND feedback_id=? ORDER BY ordinal",
                            UUID.class,
                            current.workspaceId(),
                            id))
                    .containsExactly(currentId, newerId, oldId);
            var erasure = context.getBean(FeedbackErasure.class);
            transactions.executeWithoutResult(status ->
                    erasure.eraseBasedOn(current.workspaceId(), List.of(oldId), ResultErasureCause.RETENTION));
            assertThat(feedback.findByIdAndWorkspaceId(id, current.workspaceId()))
                    .isEmpty();
        }
    }

    private ClaimedReview otherWork(ClaimedReview earlier, int number) {
        var work = earlier.work();
        return claimPull(
                work.reviewed(),
                repositories.findByNameWithOwner(work.repository()).orElseThrow(),
                items.findById(Objects.requireNonNull(earlier.item().parentId()))
                        .orElseThrow(),
                users.findByNativeIdAndProviderId(
                                work.authorNativeId(),
                                Objects.requireNonNull(work.provider().getId()))
                        .orElseThrow(),
                work.authorNativeId(),
                work.provider(),
                number,
                List.of(),
                false);
    }

    private void writeFeedback(ClaimedReview review) {
        var attempt = review.identity();
        saveAnswers(attempt, request(review));
        var reader = feedbackWriter.readers(attempt.feedback(), () -> {}).stream()
                .filter(next -> next.place() == AfterReview.Place.WORK)
                .findFirst()
                .orElseThrow();
        var answer = mapper.valueToTree(new AfterReview.WorkText(
                SUMMARY, List.of(reader.results().getFirst().id()), List.of()));
        feedbackWriter.check(attempt.feedback(), reader.id(), answer, () -> {});
        feedbackWriter.store(
                attempt.feedback(),
                () -> new AfterReview.Pieces(List.of(new AfterReview.Piece(reader.id(), answer))),
                (id, value) -> reader.id().equals(id) && answer.equals(value),
                id -> null,
                () -> {});
        assertThat(admission.sealIfComplete(attempt)).isTrue();
    }

    private AfterReview.Reader workReader(ResultAdmissionService.AdmissionIdentity attempt) {
        return feedbackWriter.readers(attempt.feedback(), () -> {}).stream()
                .filter(next -> next.place() == AfterReview.Place.WORK)
                .findFirst()
                .orElseThrow();
    }

    private void saveAnswers(ResultAdmissionService.AdmissionIdentity identity, List<PracticeAnswer> answers) {
        ReviewAnswerFixtures.save(workflowAnswers, identity, answers);
    }
}
