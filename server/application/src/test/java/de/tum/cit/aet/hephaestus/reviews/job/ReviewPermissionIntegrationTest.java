package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.RunOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.ConnectionResultErasure;
import de.tum.cit.aet.hephaestus.reviews.call.ReviewCallFixtures;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Decision;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Never;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TrialStarts;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SessionImplementor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.ResourceHolderSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The rule that says whether a review may start or go on, over the rows that it reads and beside their writers. */
class ReviewPermissionIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    /** The last lock of the held answer. */
    private static final String LAST_LOCK = "ORDER BY account_id FOR SHARE SKIP LOCKED";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ReviewPermission permission;

    @Autowired
    private ReviewMemberAiPolicy policy;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private EntityManager entities;

    @Autowired
    private TrialStarts trialStarts;

    private ReviewIntegrationData.Scenario scenario;
    private long workspace;
    private long author;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        author = Objects.requireNonNull(scenario.account().getId());
    }

    @Test
    void shouldFollowTheChoiceThatThePersonMakesWhileTheReviewRuns() {
        var run = run(review(author));

        choose(AiChoice.IN_HOUSE_ONLY);
        assertThat(permission.ask(run)).isEqualTo(new May(Set.of(DataHandlingTier.IN_HOUSE)));
        assertThat(held(run)).isEqualTo(new May(Set.of(DataHandlingTier.IN_HOUSE)));

        choose(AiChoice.NO_AI);
        assertThat(permission.ask(run)).isEqualTo(new Never(Why.AI_CHOICE, null));
        assertThat(held(run)).isEqualTo(new Never(Why.AI_CHOICE, null));
    }

    @Test
    void shouldStopWhenTheAuthorOfARunningReviewIsGone() {
        var pending = review(author);
        var run = run(pending);
        assertThat(permission.ask(run)).isInstanceOf(May.class);

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "DELETE FROM review_person WHERE workspace_id=? AND review_id=?",
                                workspace,
                                pending.review().getId()))
                .isOne();

        assertThat(permission.ask(run)).isEqualTo(new Never(Why.GONE, null));
        assertThat(held(run)).isEqualTo(new Never(Why.GONE, null));
    }

    @Test
    void shouldContinueWhenTheAssigneeOfAPracticeWithheldBeforeTheJobLeaves() {
        long assignee = Objects.requireNonNull(data.member(workspace).getId());
        var pending = review(author);
        var practice = anotherPractice(AboutRole.ASSIGNEE);
        admissions.withheld(pending, "READINESS_REFUSED", practice);
        data.freeze(pending.review(), assignee, practice);
        var run = run(pending);

        assertThat(jobs.findReviewedPeople(run.id(), workspace))
                .extracting(ReviewJobRepository.ReviewedPerson::getAccountId)
                .containsExactly(author);

        write(Writer.LEAVES, assignee);
        assertThat(permission.ask(run)).isInstanceOf(May.class);
        assertThat(held(run)).isInstanceOf(May.class);
    }

    @Test
    void shouldHoldTheAssigneesChoiceWhenCaptureWithheldTheirOnlyPractice() {
        long assignee = Objects.requireNonNull(data.member(workspace).getId());
        var pending = review(author);
        assigned(pending, assignee, AboutRole.ASSIGNEE);
        assertThat(jdbc.update("""
                UPDATE review_practice SET status='WITHHELD', reason='READINESS_REFUSED'
                WHERE workspace_id=? AND review_id=? AND about='ASSIGNEE'
                """, workspace, pending.review().getId())).isOne();
        var run = run(pending);
        assertThat(jobs.findReviewedPeople(run.id(), workspace))
                .extracting(ReviewJobRepository.ReviewedPerson::getAccountId)
                .containsExactlyInAnyOrder(author, assignee);

        var choice = meetings.meet(Tx.stopping(() -> held(run), LAST_LOCK), Tx.running(() -> {
            write(Writer.CHOOSES_NO_AI, assignee);
            return true;
        }));
        assertThat(choice.first()).isInstanceOf(May.class);
        assertThat(choice.secondWaited())
                .as("the choice waits for the held permission")
                .isTrue();
        assertThat(held(run)).isEqualTo(new Never(Why.AI_CHOICE, null));
    }

    @Test
    void shouldStopMeasurementAndFeedbackWhenThePersonChoosesNoAi() {
        var run = run(review(author));
        var kind = context.getBean(ReviewRunKind.class);
        choose(AiChoice.NO_AI);
        assertThat(kind.mayGo(run)).as("measurement").isInstanceOf(RunOwner.End.class);

        jdbc.update(
                "UPDATE review_job SET config_snapshot = config_snapshot || jsonb_build_object('feedbackOnly', true) WHERE run_id = ?",
                run.id());
        assertThat(kind.mayGo(run)).as("feedback").isInstanceOf(RunOwner.End.class);
        RunOwner.Answer held = transactions.execute(status -> kind.mayGoHeld(run));
        assertThat(held).as("a model call").isInstanceOf(RunOwner.End.class);
    }

    @Test
    void shouldStartAReviewUntilEveryPersonOfItIsHidden() {
        long other = Objects.requireNonNull(data.member(workspace).getId());
        var pending = review(author);
        assigned(pending, other);
        queue(pending);
        var run = run(pending);

        hide(author);
        assertThat(permission.ask(run)).as("one of two").isInstanceOf(May.class);
        hide(other);
        assertThat(permission.ask(run)).as("both").isEqualTo(new Never(Why.HIDDEN, EndReason.NOT_REVIEWED));
        assertThat(held(run)).isEqualTo(new Never(Why.HIDDEN, EndReason.NOT_REVIEWED));
        assigned(pending, null);
        assertThat(permission.ask(run)).as("one names nobody").isInstanceOf(May.class);
    }

    /** The rows say what admission says of a hidden person after a run, so the same practices are owed. */
    @Test
    void shouldEndAQueuedReviewOfAHiddenPersonWithTheReasonsOfAnAdmission() {
        var pending = review(author);
        queue(pending);
        hide(author);

        claim(pending);

        assertEndedForAHiddenPerson(pending);
    }

    /** The review's own end did not reach the job, as after a restart. The job may not stay first in every poll. */
    @ParameterizedTest
    @CsvSource({
        "'status=''CANCELLED'',stop_reason=''CANCELLED_BY_ADMIN'',completed_at=now()', REVIEW_ENDED",
        "cancel_requested=true, CANCELLED_BY_REQUESTER"
    })
    void shouldCancelTheJobOfAHiddenPersonWithTheStopThatItsReviewAlreadyHas(String stopped, String expected) {
        var pending = review(author);
        queue(pending);
        hide(author);
        var id = pending.review().getId();
        jdbc.update("UPDATE review SET " + stopped + " WHERE id=?", id);
        String state = "SELECT concat_ws('/',status,stop_reason,cancel_requested,completed_at) FROM review WHERE id=?";
        var before = jdbc.queryForObject(state, String.class, id);

        claim(pending);

        var job = jobs.findById(pending.jobId()).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.CANCELLED);
        assertThat(job.getCancellationReason()).isEqualTo(ReviewJobCancellationReason.valueOf(expected));
        assertThat(RuntimeJobTestData.runState(jdbc, job)).isEqualTo("ENDED");
        assertThat(jdbc.queryForObject(state, String.class, id)).isEqualTo(before);
    }

    private void assertEndedForAHiddenPerson(ReviewAdmissionData.Pending pending) {
        var id = pending.review().getId();
        assertThat(jdbc.queryForObject("SELECT status||'/'||stop_reason FROM review WHERE id=?", String.class, id))
                .isEqualTo("PARTIAL/READINESS_REFUSED");
        assertThat(jdbc.queryForList("SELECT state||'/'||reason FROM review_item WHERE review_id=?", String.class, id))
                .containsExactly("WITHHELD/ROLE_UNAVAILABLE");
        assertThat(jdbc.queryForList(
                        "SELECT status||'/'||reason FROM review_practice WHERE review_id=?", String.class, id))
                .containsExactly("WITHHELD/ROLE_UNAVAILABLE");
        assertThat(jdbc.queryForObject(
                        "SELECT status||'/'||cancellation_reason FROM review_job WHERE id=?",
                        String.class,
                        pending.jobId()))
                .isEqualTo("CANCELLED/REVIEW_ENDED");
    }

    @Test
    void shouldKeepAReviewQueuedWithItsRetriesWhileTheWorkspaceIsPaused() {
        var pending = review(author);
        queue(pending);

        // Between the offer of the run and its claim.
        claim(pending, () -> jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", workspace));

        var job = jobs.findById(pending.jobId()).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        assertThat(RuntimeJobTestData.runState(jdbc, job)).isEqualTo("QUEUED");
        assertThat(RuntimeJobTestData.spent(jdbc, job)).isZero();
    }

    /** Each row that the answer rests on: a writer of it comes after the caller, or the caller asks again. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT 1 FROM workspace WHERE id = %1$d FOR UPDATE",
                "SELECT 1 FROM account WHERE id = %2$d FOR UPDATE",
                "SELECT 1 FROM membership WHERE workspace_id = %1$d AND account_id = %2$d FOR UPDATE",
                "SELECT 1 FROM review WHERE workspace_id = %1$d FOR UPDATE",
                "SELECT 1 FROM review_job WHERE workspace_id = %1$d FOR UPDATE"
            })
    void shouldHoldEachRowOfItsAnswerAndWaitForNone(String change) {
        var run = run(review(author));
        String sql = change.formatted(workspace, author);
        Tx<Boolean> writer = Tx.stopping(
                () -> transactions.execute(status -> {
                    jdbc.queryForList(sql);
                    return true;
                }),
                sql);

        var heldFirst = meetings.meet(Tx.stopping(() -> held(run), LAST_LOCK), Tx.running(writer.work()));
        assertThat(heldFirst.first()).isInstanceOf(May.class);
        assertThat(heldFirst.secondWaited()).as("the writer waits").isTrue();

        var writerFirst = meetings.meet(writer, Tx.running(() -> held(run)));
        assertThat(writerFirst.secondWaited())
                .as("the caller waits for nothing")
                .isFalse();
        assertThat(writerFirst.second()).isEqualTo(new Later(WaitReason.BUSY));
    }

    /** Who may take a review its right to call a model, with the lock at which each of them comes before a send. */
    private enum Writer {
        LEAVES("for no key update"),
        PAUSES("for no key update"),
        CHOOSES_NO_AI("for no key update"),
        ERASES("ORDER BY v.id FOR UPDATE");

        private final String lock;

        Writer(String lock) {
            this.lock = lock;
        }
    }

    /** The request leaves before the writer commits, or never. */
    @ParameterizedTest
    @EnumSource(Writer.class)
    void shouldSendACallBeforeAWriterOfItsRightOrNever(Writer writer) {
        if (writer == Writer.ERASES) bindReview();
        long member = Objects.requireNonNull(data.member(workspace).getId());
        var pending = review(member);
        var sent = new AtomicInteger();
        Tx<AttemptCallFence.Sent> send = Tx.stopping(() -> send(pending, sent), LAST_LOCK);
        Tx<Boolean> write = Tx.stopping(
                () -> {
                    write(writer, member);
                    return true;
                },
                writer.lock);

        var writerFirst = meetings.meet(write, Tx.running(send.work()));
        assertThat(writerFirst.secondWaited()).as("the send waits for nothing").isFalse();
        assertThat(writerFirst.second()).isEqualTo(AttemptCallFence.Sent.BUSY);
        assertThat(send(pending, sent)).as("after the writer").isEqualTo(AttemptCallFence.Sent.ENDED);
        assertThat(sent).hasValue(0);

        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        if (writer == Writer.ERASES) bindReview();
        long another = Objects.requireNonNull(data.member(workspace).getId());
        var other = review(another);
        var sendFirst = meetings.meet(Tx.stopping(() -> send(other, sent), LAST_LOCK), Tx.running(() -> {
            write(writer, another);
            return sent.get();
        }));
        assertThat(sendFirst.secondWaited()).as("the writer waits").isTrue();
        assertThat(sendFirst.first()).isEqualTo(AttemptCallFence.Sent.SENT);
        assertThat(sendFirst.second()).as("sent before the writer ended").isEqualTo(1);
        assertThat(send(other, sent)).isEqualTo(AttemptCallFence.Sent.ENDED);
        assertThat(sent).hasValue(1);
    }

    @Test
    void shouldSendTwoCallsOfOneReviewBesideEachOther() {
        var pending = review(author);
        var sent = new AtomicInteger();

        var both =
                meetings.meet(Tx.stopping(() -> send(pending, sent), LAST_LOCK), Tx.running(() -> send(pending, sent)));

        assertThat(both.secondWaited()).isFalse();
        assertThat(both.first()).isEqualTo(AttemptCallFence.Sent.SENT);
        assertThat(both.second()).isEqualTo(AttemptCallFence.Sent.SENT);
        assertThat(sent).hasValue(2);
    }

    private void bindReview() {
        var connection = new Connection(workspace, IntegrationKind.GITHUB, new GitHubPatConfig(null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        var stored = context.getBean(ConnectionRepository.class).saveAndFlush(connection);
        scenario = data.onOtherWork(scenario, scenario.item().getKind(), 43L, stored.getId());
    }

    private void write(Writer writer, long member) {
        switch (writer) {
            case LEAVES -> context.getBean(MembershipService.class).leave(workspace, member);
            case PAUSES ->
                context.getBean(WorkspaceLifecycleService.class)
                        .suspendWorkspace(scenario.workspace().getWorkspaceSlug());
            case CHOOSES_NO_AI ->
                context.getBean(AccountDirectoryService.class).setAiChoice(member, AiChoice.NO_AI, null);
            case ERASES ->
                transactions.executeWithoutResult(status -> {
                    context.getBean(ConversationContextLocks.class).exclude(List.of(workspace));
                    context.getBean(ConnectionResultErasure.class)
                            .erase(new WorkspaceConnectionRef(
                                    IntegrationKind.GITHUB,
                                    workspace,
                                    null,
                                    Objects.requireNonNull(scenario.item().getConnectionId())));
                });
        }
    }

    /** The send of a model call, over the real rule and the real run. Only the kind of the model is given. */
    private AttemptCallFence.Sent send(ReviewAdmissionData.Pending pending, AtomicInteger sent) {
        var job = jobs.findById(pending.jobId()).orElseThrow();
        var model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 2L, workspace);
        var routes = mock(RunModelRoutes.class);
        when(routes.kindOf(workspace, model)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        var fence = (AttemptCallFence) ReviewCallFixtures.calls(
                jobs,
                agentRuns,
                permission,
                routes,
                mock(ReviewJobLifecycleService.class),
                mock(AttemptCopyReceipts.class),
                context.getBean(ReviewRunKind.class),
                context.getBean(PlatformTransactionManager.class));
        return fence.send(
                new CallAttempt(
                        CallSource.REVIEW,
                        job.getId(),
                        job.getAttempt(),
                        job.run().id(),
                        workspace),
                model,
                sent::incrementAndGet);
    }

    /**
     * The end of a review waits for the write fence of its person. A claim that held the rows of the person by then
     * would stop a writer that has the account and needs the membership or the workspace.
     */
    @Test
    void shouldEndAReviewAtItsClaimBesideAWriterOfThePersonsRows() {
        var pending = new AtomicReference<ReviewAdmissionData.Pending>();
        meetings.meetInBothOrders(
                () -> {
                    var fresh = review(author);
                    queue(fresh);
                    hide(author);
                    pending.set(fresh);
                },
                Tx.stopping(
                        () -> {
                            claim(pending.get());
                            return true;
                        },
                        "update review_item set"),
                Tx.stopping(
                        () -> transactions.execute(status -> {
                            jdbc.queryForList("SELECT 1 FROM account WHERE id = ? FOR UPDATE", author);
                            jdbc.queryForList("SELECT 1 FROM membership WHERE account_id = ? FOR UPDATE", author);
                            jdbc.queryForList("SELECT 1 FROM workspace WHERE id = ? FOR UPDATE", workspace);
                            return true;
                        }),
                        "FROM account WHERE id = ? FOR UPDATE"));
        assertEndedForAHiddenPerson(pending.get());
    }

    /** A second connection inside the send would let the sends use up the pool and wait for each other. */
    @Test
    void shouldReadTheHeldAnswerOnTheConnectionOfItsCallerAndWithoutAReadForEachPractice() {
        var pending = review(author);
        var run = run(pending);
        var one = measured(() -> permission.askHeld(run));
        assigned(pending, author);
        assigned(pending, author);

        var statistics = context.getBean(EntityManagerFactory.class)
                .unwrap(SessionFactory.class)
                .getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            var three = measured(() -> {
                long before = statistics.getSessionOpenCount();
                var answer = permission.askHeld(run);
                assertThat(statistics.getSessionOpenCount())
                        .as("sessions of its own")
                        .isEqualTo(before);
                return answer;
            });
            assertThat(three.value()).isInstanceOf(May.class);
            assertThat(three.statements()).as("%s", three.sql()).isEqualTo(one.statements());
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    /** Between two statements, the time limit of a send ends as an exception of its own, not as a refused statement. */
    @Test
    void shouldAskAgainWhenTheTimeOfASendRunsOutBetweenTwoStatements() {
        var run = run(review(author));
        var job = jobs.findByRunIdAndWorkspaceId(run.id(), workspace).orElseThrow();
        var slow = mock(ReviewPermission.class);
        when(slow.askHeld(run)).thenAnswer(_ -> {
            var held = (ResourceHolderSupport) Objects.requireNonNull(
                    TransactionSynchronizationManager.getResource(context.getBean(EntityManagerFactory.class)));
            assertThat(held.getTimeToLiveInMillis()).as("the limit of a send").isLessThanOrEqualTo(2000);
            var answer = permission.askHeld(run);
            entities.unwrap(SessionImplementor.class).getJdbcCoordinator().setTransactionTimeOut(0);
            return answer;
        });
        var fence = (AttemptCallFence) ReviewCallFixtures.calls(
                jobs,
                slow,
                mock(RunModelRoutes.class),
                mock(ReviewJobLifecycleService.class),
                mock(AttemptCopyReceipts.class),
                mock(ReviewRunKind.class),
                context.getBean(PlatformTransactionManager.class));
        var sent = new AtomicBoolean();

        var answer = fence.send(
                new CallAttempt(CallSource.REVIEW, job.getId(), job.getAttempt(), run.id(), workspace),
                new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 2L, workspace),
                () -> sent.set(true));

        assertThat(answer).isEqualTo(AttemptCallFence.Sent.BUSY);
        assertThat(sent).isFalse();
    }

    private ReviewAdmissionData.Pending queuedTrial() {
        var pending = admissions.onCloudModel(admissions.pending(
                scenario, Instant.now(), author, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL));
        queue(pending);
        return pending;
    }

    private boolean trialWaits(ReviewAdmissionData.Pending pending) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> trialStarts.mustWait(workspace, pending.review().getId())));
    }

    /** Queued trials do not count, or two of them would keep each other waiting. */
    @Test
    void shouldLeaveATrialQueuedWhileAnotherRuns() {
        var first = queuedTrial();
        var second = queuedTrial();
        assertThat(trialWaits(first)).isFalse();
        assertThat(trialWaits(second)).isFalse();
        jdbc.update(
                "UPDATE review SET status='RUNNING' WHERE id=?", first.review().getId());

        claim(second);

        assertThat(jdbc.queryForObject(
                        "SELECT status FROM review WHERE id=?",
                        String.class,
                        second.review().getId()))
                .isEqualTo("QUEUED");
        assertThat(trialWaits(second)).isTrue();
        jdbc.update(
                "UPDATE review SET status='COMPLETE', completed_at=now() WHERE id=?",
                first.review().getId());
        assertThat(trialWaits(second)).isFalse();
    }

    @Test
    void shouldLetOnlyOneServerStartATrialAtATime() throws Exception {
        var first = queuedTrial();
        var second = queuedTrial();
        var starting = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(trialStarts.mustWait(workspace, first.review().getId()))
                        .isFalse());
        var other = CompletableFuture.supplyAsync(() -> trialWaits(second), Thread::startVirtualThread);
        starting.commitAfter(other);
        assertThat(other.get(30, TimeUnit.SECONDS)).isTrue();
        assertThat(trialWaits(second)).isFalse();
    }

    /** A running review of the scenario's work whose job froze a cloud model. */
    private ReviewAdmissionData.Pending review(@Nullable Long developer) {
        return admissions.onCloudModel(admissions.pending(scenario, Instant.now(), developer));
    }

    private void assigned(ReviewAdmissionData.Pending pending, @Nullable Long developer) {
        assigned(pending, developer, developer == null ? null : AboutRole.AUTHOR);
    }

    private void assigned(ReviewAdmissionData.Pending pending, @Nullable Long developer, @Nullable AboutRole role) {
        admissions.assigned(
                new ReviewAdmissionData.Pending(scenario, pending.review(), pending.jobId(), developer),
                anotherPractice(role));
    }

    private Practice anotherPractice(@Nullable AboutRole role) {
        return versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "another-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                DefinitionTestFixtures.withAbout(DefinitionTestFixtures.definition(), role),
                null,
                1,
                author));
    }

    /** As the review was before its first claim. */
    private void queue(ReviewAdmissionData.Pending pending) {
        jdbc.update(
                "UPDATE review SET status='QUEUED' WHERE id=?", pending.review().getId());
        jdbc.update(
                "UPDATE review_practice SET status='QUEUED' WHERE review_id=?",
                pending.review().getId());
        RuntimeJobTestData.updateJobs(
                jdbc, "UPDATE review_job SET status='QUEUED', started_at=NULL WHERE id=?", pending.jobId());
    }

    private void claim(ReviewAdmissionData.Pending pending) {
        claim(pending, () -> {});
    }

    private void claim(ReviewAdmissionData.Pending pending, Runnable afterTheOffer) {
        var claims = SandboxReviewClaims.claimService(context, policy, permission);
        String subject = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concurrency_key FROM agent_run WHERE id=?",
                String.class,
                run(pending).id()));
        var claimed = transactions.execute(status -> {
            var lease = agentRuns.claimSubject(workspace, subject, Set.of(AgentRunKind.REVIEW));
            afterTheOffer.run();
            return claims.claimLeased(lease.orElseThrow().fence());
        });
        assertThat(claimed).isEmpty();
    }

    private <T> SqlStatementCounter.Measurement<T> measured(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> statements.measure(work)));
    }

    private AgentRunRef run(ReviewAdmissionData.Pending pending) {
        return jobs.findById(pending.jobId()).orElseThrow().run();
    }

    private Decision held(AgentRunRef run) {
        return Objects.requireNonNull(transactions.execute(status -> permission.askHeld(run)));
    }

    private void choose(AiChoice choice) {
        jdbc.update("UPDATE account SET ai_choice=?, ai_choice_at=now() WHERE id=?", choice.name(), author);
    }

    private void hide(long account) {
        jdbc.update("UPDATE membership SET hidden=true WHERE workspace_id=? AND account_id=?", workspace, account);
    }
}
