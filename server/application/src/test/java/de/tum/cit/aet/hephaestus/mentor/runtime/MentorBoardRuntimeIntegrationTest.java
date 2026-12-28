package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelRouteReader;
import de.tum.cit.aet.hephaestus.aimodels.proxy.MentorModelProxy;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.BoardReviewPrompt;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorDispatchFence;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewUse;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKeyLock;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A board's mentor attempts run under the board's own owner row and binding: claim, reclaim, renew, the sweep of
 * replaced versions and the control pass, with every ending of a board review recorded once (RV3 § 3, rows V4, V5, V7,
 * V26 and V45, board scope). No claim or control pass waits for a row that another transaction holds.
 */
class MentorBoardRuntimeIntegrationTest extends BaseIntegrationTest {
    private static final int LIMIT = 20;
    private static final Duration LEASE = Duration.ofMinutes(2);

    @Autowired
    private MentorBoardAttempts attempts;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MentorBoardAttemptRepository attemptRows;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewKeyLock reviewKeys;

    @Autowired
    private BoardReviewUse sharedWorkAi;

    @Autowired
    private MentorAttemptBasisRecorder basisRecorder;

    @Autowired
    private BoardReviewEndings endings;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorBoardOwnerRepository boardOwners;

    @Autowired
    private MentorCallSources callSources;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private LlmBudgetService budgets;

    @Autowired
    private LlmUsageRecorder usage;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private long workspace;
    private ReviewScope.Board board;

    /** The item of each board, which its reviews share. */
    private final Map<Long, Long> items = new HashMap<>();

    private final Map<Long, Long> requesters = new HashMap<>();

    @BeforeEach
    void setUp() {
        workspace = workspace();
        board = board(workspace);
        // These tests are about leases and endings, so the board AI rule permits each call.
        owner.update("UPDATE workspace SET board_reviews_enabled = true WHERE id = ?", workspace);
    }

    /** V7: a review request whose deadline passed expires, queued or leased, and its ending is recorded. */
    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "LEASED"})
    void shouldExpireABoardReviewWhoseDeadlinePassedAndWithholdItsFeedback(String state) {
        var review = request(board, "now() - interval '1 second'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() - interval '1 second'");
        if (state.equals("LEASED")) lease(attempt, "now() + interval '1 minute'", 1);

        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isZero();
        assertThat(feedback(review)).isEmpty();

        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace);
        assertThat(listed()).contains(board);
        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(row("mentor_request", review.request()))
                .containsEntry("state", "EXPIRED")
                .containsEntry("end_reason", "DEADLINE_PASSED")
                .containsEntry("post_outcome", "NOT_RUN")
                .containsEntry("work_outcome", null)
                .containsEntry("advice_outcome", null)
                .containsEntry("contact_outcome", null);
        assertThat(row("mentor_attempt", attempt))
                .containsEntry("state", "ENDED")
                .containsEntry("end_reason", "REQUEST_EXPIRED");
        assertThat(feedback(review)).containsExactly("SILENT:DEADLINE_PASSED");
    }

    /**
     * V26: a lapsed lease with no claim left fails the request, and its ending is recorded. A lapsed lease with one claim
     * left is taken again, at the next epoch.
     */
    @Test
    void shouldFailAnExhaustedBoardAttemptAndReclaimOneWithAClaimLeft() {
        var exhausted = request(board, "now() + interval '1 hour'");
        UUID spent = attempt(exhausted, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(spent, "now() - interval '1 second'", MentorAttempt.MAX_CLAIMS);
        var retried = request(board, "now() + interval '1 hour'");
        UUID left = attempt(retried, WorkClass.CALLBACK, "now() + interval '1 hour'");
        lease(left, "now() - interval '1 second'", MentorAttempt.MAX_CLAIMS - 1);

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        var reclaimed = attempts.claim(board, WorkClass.CALLBACK, LIMIT, LEASE);

        assertThat(row("mentor_request", exhausted.request()))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "ATTEMPTS_EXHAUSTED")
                .containsEntry("post_outcome", "NOT_RUN");
        assertThat(row("mentor_attempt", spent)).containsEntry("end_reason", "ATTEMPTS_EXHAUSTED");
        assertThat(feedback(exhausted)).containsExactly("SILENT:ATTEMPTS_EXHAUSTED");
        assertThat(reclaimed).singleElement().satisfies(lease -> {
            assertThat(lease.attemptId()).isEqualTo(left);
            assertThat(lease.leaseEpoch()).isEqualTo(MentorAttempt.MAX_CLAIMS);
        });
        assertThat(row("mentor_request", retried.request())).containsEntry("state", "RUNNING");
        assertThat(row("mentor_attempt", left)).containsEntry("claims", MentorAttempt.MAX_CLAIMS);
        assertThat(feedback(retried)).isEmpty();
    }

    /**
     * A provider's timeout or server error names the provider in the board's record. An empty answer and a call that
     * our own deadline cut short give no such evidence.
     */
    @ParameterizedTest
    @CsvSource({
        "ERROR, PROVIDER_UNAVAILABLE",
        "TIMEOUT, PROVIDER_UNAVAILABLE",
        "DEADLINE, ATTEMPTS_EXHAUSTED",
        "EMPTY, ATTEMPTS_EXHAUSTED"
    })
    void shouldNameTheProviderWhenItFailedTheLastClaimOfABoardReview(String failure, String reason) throws Exception {
        try (var upstream = new MockWebServer()) {
            upstream.start();
            upstream.enqueue(
                    switch (failure) {
                        case "ERROR", "TIMEOUT" ->
                            new MockResponse.Builder()
                                    .code(failure.equals("TIMEOUT") ? 408 : 503)
                                    .addHeader("Content-Type", "application/json")
                                    .body("{}")
                                    .build();
                        case "DEADLINE" ->
                            new MockResponse.Builder()
                                    .headersDelay(1, TimeUnit.MINUTES)
                                    .build();
                        default ->
                            new MockResponse.Builder()
                                    .addHeader("Content-Type", "application/json")
                                    .build();
                    });
            var review = request(board, "now() + interval '1 hour'");
            UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
            lease(attempt, "now() + interval '1 minute'", MentorAttempt.MAX_CLAIMS);

            var answer = ask(upstream, review, attempt);
            assertThat(upstream.getRequestCount()).isOne();
            assertThat(answer).isNotInstanceOf(ReviewModelCalls.Answer.Called.class);
            owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", attempt);

            assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT))
                    .isOne();

            assertThat(row("mentor_request", review.request()))
                    .containsEntry("state", "FAILED")
                    .containsEntry("end_reason", reason)
                    .containsEntry("post_outcome", "NOT_RUN");
            assertThat(row("mentor_attempt", attempt)).containsEntry("end_reason", reason);
            assertThat(feedback(review)).containsExactly("SILENT:" + reason);
        }
    }

    /**
     * A provider that accepts no connection bills nothing, so none of its calls keeps a cost bound that the workspace's
     * monthly budget would count. After three failures the connection pauses, so the call of the next request never
     * leaves. Its row still names the provider when that was the request's last claim.
     */
    @Test
    void shouldHoldNoBudgetAndNameTheProviderWhenItsPauseRefusedTheLastClaim() throws Exception {
        String unreachable;
        try (var upstream = new MockWebServer()) {
            upstream.start();
            unreachable = upstream.url("/").toString();
        }
        var routed = MentorModelProxy.model(context, owner, workspace, unreachable);
        var calls = calls(routed);
        var failing = request(board, "now() + interval '1 hour'");
        UUID failed = attempt(failing, WorkClass.CALLBACK, "now() + interval '1 hour'");
        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS; claim++) {
            lease(failed, "now() + interval '1 minute'", claim);
            assertThat(calls.ask(call(routed, failing, failed, claim)))
                    .isNotInstanceOf(ReviewModelCalls.Answer.Called.class);
        }
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(attempt, "now() + interval '1 minute'", MentorAttempt.MAX_CLAIMS);

        assertThat(calls.ask(call(routed, review, attempt, MentorAttempt.MAX_CLAIMS)))
                .isNotInstanceOf(ReviewModelCalls.Answer.Called.class);

        assertThat(ledger(failed))
                .hasSize(MentorAttempt.MAX_CLAIMS)
                .allSatisfy(call -> assertThat(call).doesNotContainEntry("failure", "upstream_paused"));
        assertThat(ledger(attempt))
                .singleElement()
                .satisfies(call -> assertThat(call).containsEntry("failure", "upstream_paused"));
        assertThat(Stream.concat(ledger(failed).stream(), ledger(attempt).stream()))
                .allSatisfy(call -> {
                    assertThat(call).containsEntry("call_state", "ENDED").containsEntry("pricing_state", "PRICED");
                    assertThat((BigDecimal) call.get("cost_usd")).isZero();
                });
        owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", attempt);
        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(row("mentor_request", review.request()))
                .containsEntry("state", "FAILED")
                .containsEntry("end_reason", "PROVIDER_UNAVAILABLE");
        assertThat(feedback(review)).containsExactly("SILENT:PROVIDER_UNAVAILABLE");
    }

    /** The rows of the attempt's calls. */
    private List<Map<String, @Nullable Object>> ledger(UUID attempt) {
        return owner.queryForList(
                "SELECT call_state, pricing_state, cost_usd, call_failure ->> 'kind' AS failure FROM llm_usage_event"
                        + " WHERE source_type = 'MENTOR_ATTEMPT' AND source_id = ?",
                attempt);
    }

    /** One call of the board attempt's last claim through the real gateway. */
    private ReviewModelCalls.Answer ask(MockWebServer upstream, Review review, UUID attempt) {
        var routed = MentorModelProxy.model(
                context, owner, workspace, upstream.url("/").toString());
        return calls(routed).ask(call(routed, review, attempt, MentorAttempt.MAX_CLAIMS));
    }

    /** The real gateway, which counts its own failures of the provider. The route and the send fence let a call pass. */
    private ReviewModelCalls calls(RunModelRouteReader.Routed routed) {
        var routes = mock(RunModelRouteReader.class);
        when(routes.read(any())).thenReturn(Optional.of(routed));
        MentorDispatchFence fence = (attemptId, epoch, route, session, send) -> {
            send.run();
            return MentorDispatchFence.Admission.SENT;
        };
        return MentorModelProxy.gateway(context, fence, routes, () -> null).calls();
    }

    private ReviewModelCalls.Call call(RunModelRouteReader.Routed routed, Review review, UUID attempt, int claim) {
        return new ReviewModelCalls.Call(
                attempt,
                claim,
                Instant.now().plusSeconds(5),
                board,
                MentorModelProxy.route(workspace, routed),
                new SealedReviewRef(workspace, review.review(), UUID.randomUUID(), "digest"),
                new BoardReviewPrompt("You review work.", "The work.", "post", "Post.", "{\"type\":\"object\"}"),
                false);
    }

    /** V45: an ending that already committed is not written again: one record, and the request stays. */
    @Test
    void shouldWriteAnEndingOnceWhenTheControlPassRunsAgain() {
        var review = request(board, "now() - interval '1 second'");
        attempt(review, WorkClass.BACKGROUND, "now() - interval '1 second'");
        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        var settled = row("mentor_request", review.request());

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isZero();

        assertThat(row("mentor_request", review.request())).isEqualTo(settled);
        assertThat(feedback(review)).containsExactly("SILENT:DEADLINE_PASSED");
    }

    /** V4: a settled request, or an ended attempt, takes no claim, no renew and no second ending. */
    @Test
    void shouldLeaveASettledBoardRequestAlone() {
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        var lease = attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE).getFirst();
        owner.update(
                "UPDATE mentor_request SET state = 'FAILED', end_reason = 'NOT_ADMITTED', settled_at = now()"
                        + " WHERE id = ?",
                review.request());
        owner.update(
                "UPDATE mentor_attempt SET state = 'ENDED', end_reason = 'NOT_ADMITTED', ended_at = now()"
                        + " WHERE id = ?",
                attempt);
        owner.update("UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?", review.request());

        assertThat(attempts.renew(lease, LEASE)).isFalse();
        assertThat(attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE)).isEmpty();
        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isZero();

        assertThat(row("mentor_request", review.request())).containsEntry("end_reason", "NOT_ADMITTED");
        assertThat(feedback(review)).isEmpty();
    }

    /** V5: the holder of a lapsed lease loses it to the next claim; only the new holder renews. */
    @Test
    void shouldRenewOnlyTheLatestLeaseOfABoardAttempt() {
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        var first = attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE).getFirst();
        owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", attempt);

        var second = attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE).getFirst();

        assertThat(second.leaseEpoch()).isEqualTo(first.leaseEpoch() + 1);
        assertThat(attempts.renew(first, LEASE)).isFalse();
        assertThat(attempts.renew(second, LEASE)).isTrue();
        assertThat(row("mentor_attempt", attempt)).containsEntry("lease_epoch", second.leaseEpoch());
    }

    @Test
    void shouldRefuseBoardRenewalWhenTheLeaseLapsesDuringTheWaitForTheAttempt() throws Exception {
        var review = request(board, "now() + interval '1 hour'");
        attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        var lease = attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE).getFirst();
        assertThat(attempts.renew(lease, LEASE)).isTrue();

        MentorAttemptLeaseWait.assertRefused(
                owner, lease.attemptId(), "board renewal", () -> attempts.renew(lease, LEASE));
    }

    /**
     * A renew-shaped write extends the last claim's lapsed lease and commits after the control pass read the lapse
     * without a lock. The pass reads the request's rule again under the request lock, so the extended lease runs on.
     */
    @Test
    void shouldKeepABoardLeaseThatWasExtendedWhileTheControlPassReadItsLapse() throws Exception {
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        assertThat(attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE)).hasSize(1);

        var controlled = MentorAttemptLeaseWait.controlAfterExtension(owner, review.request(), attempt, seen -> {
            var pass = new MentorBoardAttempts(
                    MentorAttemptLeaseWait.watched(MentorBoardAttemptRepository.class, attemptRows, seen),
                    boardOwners,
                    workspaceLocks,
                    copies,
                    owners,
                    endings,
                    reviewKeys,
                    sharedWorkAi,
                    List.of(),
                    basisRecorder);
            return Objects.requireNonNull(new TransactionTemplate(transactions)
                    .execute(status -> pass.control(board, MentorRequest.Kind.REVIEW, LIMIT)));
        });

        assertThat(controlled.seen().candidates(MentorBoardAttemptRepository.Overdue.class))
                .as("the pass read the lapse without a lock")
                .extracting(
                        MentorBoardAttemptRepository.Overdue::getRequest,
                        MentorBoardAttemptRepository.Overdue::getReason)
                .containsExactly(tuple(review.request(), "ATTEMPTS_EXHAUSTED"));
        assertThat(controlled.seen().rechecks())
                .as("the pass read the rule again under the request lock")
                .isOne();
        assertThat(controlled.settled()).isZero();
        assertThat(row("mentor_attempt", attempt)).containsEntry("state", "LEASED");
        assertThat(owner.queryForObject(
                        "SELECT leased_until FROM mentor_attempt WHERE id = ?", Timestamp.class, attempt))
                .as("the extended lease")
                .isEqualTo(controlled.extendedUntil());
        assertThat(row("mentor_request", review.request())).containsEntry("state", "RUNNING");
        assertThat(feedback(review)).isEmpty();
    }

    /**
     * Follow-up 20: the proxy learns a board attempt's owner from the database only while that lease epoch holds the
     * attempt and the lease has not lapsed: the board, its workspace and the review it answers, and no account.
     */
    @Test
    void shouldNameABoardAttemptsOwnerOnlyWhileItsLeaseHoldsIt() {
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(attempt, "now() + interval '1 minute'", 1);

        assertThat(callSources.source(attempt, 1))
                .contains(new MentorCallSources.Source(workspace, board.boardId(), review.review()));
        assertThat(callSources.source(attempt, 2)).as("another epoch").isEmpty();
        owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", attempt);
        assertThat(callSources.source(attempt, 1)).as("a lapsed lease").isEmpty();
    }

    /**
     * A board's call names no account, so its ledger row needs only the copy fence, and only while the lease holds the
     * attempt.
     */
    @Test
    void shouldHoldABoardCallsLedgerRowOnlyWhileItsLeaseHoldsTheAttempt() {
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(attempt, "now() + interval '1 minute'", 1);
        var tx = new TransactionTemplate(transactions);

        assertThat(tx.<Boolean>execute(status -> callSources.holdForCall(attempt, 1)))
                .isTrue();
        assertThat(tx.<Boolean>execute(status -> callSources.holdForCall(attempt, 2)))
                .as("another epoch")
                .isFalse();
        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        assertThat(tx.<Boolean>execute(status -> callSources.holdForCall(attempt, 1)))
                .as("a suspended workspace")
                .isFalse();
        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace);
        owner.update("UPDATE mentor_attempt SET leased_until = now() - interval '1 second' WHERE id = ?", attempt);
        assertThat(tx.<Boolean>execute(status -> callSources.holdForCall(attempt, 1)))
                .as("a lapsed lease")
                .isFalse();
    }

    /**
     * The call holds its budget and has not written its row when the purge starts. The purge must wait before it locks
     * the workspace against the row's foreign key. Else each waits for the other.
     */
    @Test
    void shouldLetAPurgeWaitUntilTheCallsRowCommits() throws Exception {
        WorkspaceTestFixtures.chooseTestBudgets(owner, workspace);
        var review = request(board, "now() + interval '1 hour'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(attempt, "now() + interval '1 minute'", 1);
        String slug = workspaces.findById(workspace).orElseThrow().getWorkspaceSlug();
        var opened = new AtomicReference<UUID>();
        var call = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> {
                    assertThat(callSources.holdForCall(attempt, 1)).isTrue();
                    assertThat(budgets.hold(
                                    workspace,
                                    UsageSourceType.MENTOR_ATTEMPT,
                                    UsageFundingSource.INSTANCE,
                                    UsagePricingState.NO_CHARGE,
                                    BigDecimal.ZERO))
                            .isEqualTo(LlmBudgetHold.FITS);
                },
                () -> opened.set(usage.open(freeCall(attempt, review))));

        var purge = CompletableFuture.runAsync(() -> lifecycle.purgeWorkspace(slug));
        call.commitAfter(purge, () -> assertThat(purge).isNotDone());

        purge.get(20, TimeUnit.SECONDS);
        assertThat(opened.get()).isNotNull();
        assertThat(owner.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, workspace))
                .isEqualTo("PURGED");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM llm_budget WHERE workspace_id = ?", Long.class, workspace))
                .isZero();
    }

    private LlmUsageRecorder.OpenCall freeCall(UUID attempt, Review review) {
        return new LlmUsageRecorder.OpenCall(
                workspace,
                null,
                null,
                UsageSourceType.MENTOR_ATTEMPT.name(),
                UsageSourceType.MENTOR_ATTEMPT,
                attempt,
                1,
                review.review(),
                ModelKind.CHAT,
                null,
                "free-model",
                new LlmPriceSnapshot(
                        UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE, null, null, null, null, null, null),
                BigDecimal.ZERO,
                null,
                Instant.now().plusSeconds(600));
    }

    /** A board holds at most two leases, and background work at most one of them, as a person does. */
    @Test
    void shouldLeaseAtMostTwoAttemptsPerBoardAndOneInTheBackground() {
        for (var workClass :
                List.of(WorkClass.BACKGROUND, WorkClass.BACKGROUND, WorkClass.CALLBACK, WorkClass.CALLBACK))
            attempt(request(board, "now() + interval '1 hour'"), workClass, "now() + interval '1 hour'");
        var otherBoard = board(workspace);
        attempt(request(otherBoard, "now() + interval '1 hour'"), WorkClass.BACKGROUND, "now() + interval '1 hour'");

        assertThat(attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE)).hasSize(1);
        assertThat(attempts.claim(board, WorkClass.CALLBACK, LIMIT, LEASE)).hasSize(1);
        assertThat(attempts.claim(board, WorkClass.CALLBACK, LIMIT, LEASE)).isEmpty();
        assertThat(attempts.claim(otherBoard, WorkClass.BACKGROUND, LIMIT, LEASE))
                .as("another board's leases count apart")
                .hasSize(1);
    }

    /** The sweep: an attempt of a version that a newer version of its request replaced ends at the next claim. */
    @Test
    void shouldEndABoardAttemptThatANewerRequestVersionReplaced() {
        var review = request(board, "now() + interval '1 hour'");
        UUID replaced = attempt(review, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        owner.update("UPDATE mentor_request SET version = 2 WHERE id = ?", review.request());

        assertThat(attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE)).isEmpty();

        assertThat(row("mentor_attempt", replaced))
                .containsEntry("state", "ENDED")
                .containsEntry("end_reason", "VERSION_STALE");
    }

    /**
     * Never waits: while another transaction holds the workspace, the board's owner row, the review or the board, the
     * claim and the control pass return at once and write nothing; a held board rolls the pass back. Once the row is
     * free, the next pass ends the review once.
     */
    @ParameterizedTest
    @ValueSource(strings = {"workspace", "mentor_board_owner", "review", "captured_work"})
    void shouldNeverWaitForAHeldRowAndEndTheReviewOnceItIsFree(String held) throws Exception {
        var review = request(board, "now() - interval '1 second'");
        UUID attempt = attempt(review, WorkClass.BACKGROUND, "now() - interval '1 second'");
        String lock = switch (held) {
            case "workspace" -> "SELECT 1 FROM workspace WHERE id = " + workspace;
            case "mentor_board_owner" -> "SELECT 1 FROM mentor_board_owner WHERE board_id = " + board.boardId();
            case "review" -> "SELECT 1 FROM review WHERE id = '" + review.review() + "'";
            default -> "SELECT 1 FROM captured_work WHERE id = " + board.boardId();
        };

        whileHeld(lock + " FOR UPDATE", () -> {
            if (held.equals("captured_work")) {
                assertThatThrownBy(() -> soon(() -> attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)))
                        .hasRootCauseInstanceOf(BoardReviewEndings.Busy.class);
            } else {
                assertThat(soon(() -> attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)))
                        .isZero();
            }
            if (held.equals("workspace") || held.equals("mentor_board_owner")) {
                assertThat(soon(() -> attempts.claim(board, WorkClass.BACKGROUND, LIMIT, LEASE)))
                        .isEmpty();
            }
            assertThat(row("mentor_request", review.request())).containsEntry("state", "OPEN");
            assertThat(row("mentor_attempt", attempt)).containsEntry("state", "QUEUED");
            assertThat(feedback(review)).isEmpty();
        });

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(feedback(review)).containsExactly("SILENT:DEADLINE_PASSED");
    }

    /**
     * A workspace purge holds the workspace and then deletes the board's rows. Beside a pass that holds it first, the
     * pass returns at once; after it, the purge's deletion leaves no board row behind.
     */
    @Test
    void shouldSkipABoardWhoseWorkspaceIsBeingPurgedAndLeaveNothingAfterThePurge() throws Exception {
        var review = request(board, "now() - interval '1 second'");
        attempt(review, WorkClass.BACKGROUND, "now() - interval '1 second'");
        var latch = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var purge = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList("SELECT 1 FROM workspace WHERE id = ? FOR UPDATE", Integer.class, workspace);
            owner.queryForList(
                    "SELECT 1 FROM captured_work WHERE workspace_id = ? FOR UPDATE", Integer.class, workspace);
            latch.countDown();
            await(release);
            owner.update("DELETE FROM captured_work WHERE id = ?", board.boardId());
        }));
        latch.await();
        try {
            assertThat(soon(() -> attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)))
                    .isZero();
        } finally {
            release.countDown();
            purge.get(10, TimeUnit.SECONDS);
        }

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isZero();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_request WHERE id = ?", Long.class, review.request()))
                .isZero();
        assertThat(feedback(review)).isEmpty();
    }

    /**
     * The board's binding opens only its own rows: its pass ends neither another board's overdue review nor a member's
     * personal review in the same workspace.
     */
    @Test
    void shouldEndOnlyTheBoundBoardsRequests() {
        var otherBoard = board(workspace);
        var others = request(otherBoard, "now() - interval '1 second'");
        attempt(others, WorkClass.BACKGROUND, "now() - interval '1 second'");
        long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        UUID personal = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now() - interval '3 hours', now() - interval '1 second')
                """, personal, member, UUID.randomUUID(), review(workspace, null), workspace);
        var own = request(board, "now() - interval '1 second'");
        attempt(own, WorkClass.BACKGROUND, "now() - interval '1 second'");

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();

        assertThat(row("mentor_request", own.request())).containsEntry("state", "EXPIRED");
        assertThat(row("mentor_request", others.request())).containsEntry("state", "OPEN");
        assertThat(row("mentor_request", personal)).containsEntry("state", "OPEN");
        assertThat(feedback(others)).isEmpty();
    }

    /** One pass ends at most one review, because nothing may lock after its feedback; the next pass ends the next. */
    @Test
    void shouldEndOneBoardReviewPerPassWhenSeveralAreOverdue() {
        var first = request(board, "now() - interval '2 seconds'");
        attempt(first, WorkClass.BACKGROUND, "now() - interval '1 second'");
        var second = request(board, "now() - interval '1 second'");
        attempt(second, WorkClass.BACKGROUND, "now() - interval '1 second'");

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(feedback(first)).containsExactly("SILENT:DEADLINE_PASSED");
        assertThat(feedback(second)).isEmpty();

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(feedback(second)).containsExactly("SILENT:DEADLINE_PASSED");
        assertThat(row("mentor_request", second.request())).containsEntry("state", "EXPIRED");
    }

    /**
     * A renew holds the board's owner row until it commits. A claim beside it that sees the lease's old end as lapsed
     * skips the board, so the board never runs two background leases.
     */
    @Test
    void shouldLeaveOneBackgroundLeaseWhenARenewRunsBesideAClaim() throws Exception {
        var running = request(board, "now() + interval '2 hours'");
        UUID attempt = attempt(running, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(attempt, "now() + interval '2 seconds'", 1);
        var waiting = request(board, "now() + interval '2 hours'");
        attempt(waiting, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        var lease = new BoardAttemptLease(
                board,
                attempt,
                running.request(),
                1,
                WorkClass.BACKGROUND,
                1,
                (UUID) Objects.requireNonNull(row("mentor_attempt", attempt).get("lease_token")),
                Instant.now());
        var renewed = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var renewal = CompletableFuture.supplyAsync(() -> new TransactionTemplate(transactions).execute(status -> {
            boolean held = attempts.renew(lease, LEASE);
            renewed.countDown();
            await(release);
            return held;
        }));
        assertThat(renewed.await(10, TimeUnit.SECONDS)).isTrue();
        try {
            // The renew has not committed, so the lease's old end is what a claim reads.
            Awaitility.await()
                    .atMost(5, TimeUnit.SECONDS)
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT leased_until <= clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            attempt)));
            assertThat(soon(() -> attempts.claim(board, WorkClass.BACKGROUND, 2, LEASE)))
                    .isEmpty();
        } finally {
            release.countDown();
        }
        assertThat(renewal.get(10, TimeUnit.SECONDS)).isTrue();
        assertThat(owner.queryForObject("""
                        SELECT count(*) FROM mentor_attempt WHERE board_id = ? AND state = 'LEASED'
                            AND work_class = 'BACKGROUND' AND leased_until > clock_timestamp()
                        """, Integer.class, board.boardId())).isOne();
    }

    /**
     * A board mentor run waits for the copy fence before it shares the workspace row. An erasure admission holds the
     * copy fence while it waits for a person's key, and a member sync holds that key while it waits for the workspace.
     * A run that shared the workspace while it waited for the fence would close that cycle of three (#6803). Here the
     * fence is held, and the waiting run must leave the workspace row free.
     */
    @Test
    void shouldHoldNoWorkspaceRowWhileABoardRunWaitsForTheCopyFence() throws Exception {
        var running = request(board, "now() + interval '2 hours'");
        UUID attempt = attempt(running, WorkClass.BACKGROUND, "now() + interval '1 hour'");
        lease(attempt, "now() + interval '1 minute'", 1);
        var lease = new BoardAttemptLease(
                board,
                attempt,
                running.request(),
                1,
                WorkClass.BACKGROUND,
                1,
                (UUID) Objects.requireNonNull(row("mentor_attempt", attempt).get("lease_token")),
                Instant.now());
        var read = new CompletableFuture<BoardReadHold>();
        whileHeld("SELECT 1 FROM pg_advisory_xact_lock(2165, 1)", () -> {
            var _ = read.completeAsync(() -> new TransactionTemplate(transactions)
                    .execute(status -> attempts.holdForRead(lease, List.of(running.review()))));
            Awaitility.await()
                    .atMost(10, TimeUnit.SECONDS)
                    .until(() -> Integer.valueOf(1)
                            .equals(owner.queryForObject(
                                    "SELECT count(*)::int FROM pg_locks WHERE locktype = 'advisory' AND classid = 2165"
                                            + " AND objid = 1 AND NOT granted",
                                    Integer.class)));
            assertThat(read).isNotDone();
            assertThat(owner.queryForObject(
                            "SELECT 1 FROM workspace WHERE id = ? FOR UPDATE NOWAIT", Integer.class, workspace))
                    .as("the waiting run holds no lock on the workspace row")
                    .isEqualTo(1);
        });
        // The probe is the proof; after the release the read only has to finish without an error.
        assertThat(read).succeedsWithin(Duration.ofSeconds(10));
    }

    /** The pass lists a board while it has a live request or a sealed review that waits, in order, after a cursor. */
    @Test
    void shouldListTheBoardsWithMentorWorkInOrder() {
        long elsewhere = workspace();
        var waiting = board(elsewhere);
        owner.update("""
                INSERT INTO mentor_event(id, kind, disposition, workspace_id, review_id, job_id, admission_digest,
                    occurred_at, received_at, owner_kind, board_id)
                VALUES (gen_random_uuid(), 'REVIEW_SEALED', 'PENDING', ?, ?, gen_random_uuid(), ?, now(), now(),
                    'BOARD', ?)
                """, elsewhere, review(elsewhere, waiting), "a".repeat(64), waiting.boardId());
        var live = request(board, "now() - interval '1 second'");
        attempt(live, WorkClass.BACKGROUND, "now() - interval '1 second'");
        var idle = board(workspace);

        assertThat(listed()).contains(board, waiting).doesNotContain(idle);
        assertThat(attempts.boards(board, 1_000)).as("after the cursor").doesNotContain(board);

        assertThat(attempts.control(board, MentorRequest.Kind.REVIEW, LIMIT)).isOne();
        assertThat(listed()).doesNotContain(board).contains(waiting);
    }

    @Test
    void shouldListTheNextBoardWhileTheFirstWorkspaceIsPaused() {
        var next = board(workspace());
        var after = new ReviewScope.Board(workspace, 0);
        String deadline = "now() + interval '1 hour'";
        attempt(request(board, deadline), WorkClass.BACKGROUND, deadline);
        attempt(request(next, deadline), WorkClass.BACKGROUND, deadline);

        owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", workspace);
        assertThat(attempts.boards(after, 1)).containsExactly(next);

        owner.update("UPDATE workspace SET status = 'ACTIVE' WHERE id = ?", workspace);
        assertThat(attempts.boards(after, 1)).containsExactly(board);
    }

    private List<ReviewScope.Board> listed() {
        var all = new ArrayList<ReviewScope.Board>();
        ReviewScope.@Nullable Board after = null;
        List<ReviewScope.Board> page;
        do {
            page = attempts.boards(after, 100);
            all.addAll(page);
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == 100);
        return all;
    }

    /** A request and the review that it answers. */
    private record Review(UUID review, UUID request) {}

    private Review request(ReviewScope.Board owning, String deadline) {
        UUID review = review(owning.workspaceId(), owning);
        UUID request = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, board_id)
                VALUES (?, NULL, 'REVIEW', ?, ?, ?, 1, 'OPEN', now() - interval '3 hours', %s, 'BOARD', ?)
                """.formatted(deadline), request, UUID.randomUUID(), review, owning.workspaceId(), owning.boardId());
        return new Review(review, request);
    }

    private UUID attempt(Review review, WorkClass workClass, String deadline) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, board_id, workspace_id)
                SELECT ?, r.account_id, r.id, 1, ?, 'QUEUED', 0, 0, now() - interval '1 minute', %s, now(), 'BOARD', r.board_id,
                    r.workspace_id
                FROM mentor_request r WHERE r.id = ?
                """.formatted(deadline), attempt, workClass.name(), review.request());
        return attempt;
    }

    private void lease(UUID attempt, String until, int claims) {
        owner.update(
                "UPDATE mentor_attempt SET state = 'LEASED', lease_epoch = ?, claims = ?, lease_token = ?,"
                        + " leased_until = %s WHERE id = ?".formatted(until),
                claims,
                claims,
                UUID.randomUUID(),
                attempt);
    }

    /** A review of the board that the board producer took, or a person's review when no board is given. */
    private UUID review(long in, ReviewScope.@Nullable Board of) {
        Long item = of == null
                ? owner.queryForObject(
                        """
                        INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                        RETURNING id
                        """, Long.class, in, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE))
                : items.computeIfAbsent(of.boardId(), board -> owner.queryForObject("""
                        INSERT INTO item(workspace_id, kind, source_id, created_at)
                        VALUES (?, 'design.board', ?, now()) RETURNING id
                        """, Long.class, in, board));
        UUID review = UUID.randomUUID();
        // A review's audience never changes after insert, so it is written as the review is.
        owner.update(
                """
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,
                    audience, feedback_producer, requested_by_id)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), ?, ?, ?, ?)
                """,
                review,
                in,
                item,
                item,
                in,
                of == null ? "ITEM_REVISION" : "SUBMITTED_VERSION",
                of == null ? "PERSONAL" : "BOARD",
                of == null ? null : "BOARD",
                of == null ? null : requesters.get(in));
        return review;
    }

    private ReviewScope.Board board(long in) {
        long id = BoardRows.board(in);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofBoardJob(in, id);
            var _ = boardOwners.upsert(in, id);
        });
        return new ReviewScope.Board(in, id);
    }

    private long workspace() {
        var member = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        requesters.put(member.workspace(), member.account());
        return member.workspace();
    }

    private Map<String, @Nullable Object> row(String table, UUID id) {
        return owner.queryForMap("SELECT * FROM " + table + " WHERE id = ?", id);
    }

    private List<@Nullable String> feedback(Review review) {
        return owner.queryForList(
                "SELECT state || ':' || coalesce(reason, 'null') FROM review_feedback WHERE review_id = ?",
                String.class,
                review.review());
    }

    /** Runs the check while another transaction holds the rows that the statement locks. */
    private void whileHeld(String lock, ThrowingRunnable check) throws Exception {
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var other = CompletableFuture.runAsync(() -> ownerTransaction().executeWithoutResult(status -> {
            owner.queryForList(lock, Integer.class);
            locked.countDown();
            await(release);
        }));
        locked.await();
        try {
            check.run();
        } finally {
            release.countDown();
            other.get(10, TimeUnit.SECONDS);
        }
    }

    /** The call's result, which must come without waiting for the held row. */
    private static <T> T soon(Supplier<T> call) throws Exception {
        return CompletableFuture.supplyAsync(call).get(5, TimeUnit.SECONDS);
    }

    private TransactionTemplate ownerTransaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
