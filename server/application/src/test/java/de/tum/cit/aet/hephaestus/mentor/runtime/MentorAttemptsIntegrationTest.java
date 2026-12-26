package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmCallPermitsTestFixtures;
import de.tum.cit.aet.hephaestus.aimodels.proxy.MentorModelProxy;
import de.tum.cit.aet.hephaestus.mentor.runtime.AttemptCredential.PayerKind;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisEdgeRef;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCommitments;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/** The attempt leases of R2-DESIGN.md (T11, T13b, Own, Fence, Renew): claims, reclaims, renewals and the dispatch fence. */
class MentorAttemptsIntegrationTest extends BaseIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final long MODEL = 7;
    private static final long CONNECTION = 9;
    private static final DataHandlingTier CLOUD = DataHandlingTier.CLOUD;

    @Autowired
    private MentorSourceRepository rows;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private ReviewEndings endings;

    @Autowired
    private ExhaustedClaims exhausted;

    /** The Slack adapter that the server wires for the mentor's store evidence. */
    @Autowired
    private MentorSourceEvidence sourceEvidence;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private Removals removals;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    /** The server's one lease bean, as the proxy reads it. */
    @Autowired
    private PersonalAttemptLeases personalLeases;

    /** The server's personal admission, whose grant checks a credential through {@link #personalLeases}. */
    @Autowired
    private PersonalModelAdmission serverAdmission;

    @Autowired
    private ApplicationContext context;

    private static final ReviewModelCalls.Prompt QUESTION = new Question(
            "You answer a person's question about their own work.",
            "What should I check first?",
            "answer",
            "Answer the question.",
            "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}");

    private static final String ARGUMENTS = "{\"text\":\"Check the tests first.\"}";

    /** The provider's answer: a call of the one tool, and what the call used. */
    private static final String PROVIDER_ANSWER = """
            {"id":"c1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","tool_calls":
            [{"id":"t1","type":"function","function":{"name":"answer","arguments":"{\\"text\\":\\"Check the tests first.\\"}"}}]},
            "finish_reason":"tool_calls"}],"usage":{"prompt_tokens":12,"completion_tokens":3,"total_tokens":15}}
            """;

    /** The model calls that reached the provider. */
    private final AtomicInteger providerCalls = new AtomicInteger();

    private volatile HttpStatus providerAnswer = HttpStatus.OK;
    private volatile boolean poolHasRoom = true;
    /** The pool of the personal calls, which a throttled answer pauses. */
    private final LlmCallPoolRepository pool = LlmCallPermitsTestFixtures.poolWithRoom();

    @Autowired
    private MentorReviewIntakePass reviewIntake;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final long binding = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    private long workspace;
    /** Where the asker asks: a DM unless a test asks in a channel, the only place that the Slack store keeps. */
    private String container = "D" + binding;

    private MentorAuthorization authorization;

    @Autowired
    private PersonalTurnCommitments commitments;

    @Autowired
    private MentorAttemptBasisRecorder basisRecorder;

    @Autowired
    private MentorAttemptBasisWrites basisWrites;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * The personal model admission (MB1a): it admits the route of {@link #personal} and authorizes its results while it
     * holds.
     */
    private PersonalModelAdmission personalAdmission;

    private volatile PersonalAdmission personalDecision;
    private volatile PersonalResultAuthority resultAuthority = PersonalResultAuthority.AUTHORIZED;
    private MentorIntake intake;
    private MentorAttempts attempts;
    private long account;
    /** What the authorization port answers for a stored stamp; false is a revoke. */
    private volatile boolean authorized = true;
    /** Whether the personal grant that the stamp names has ended, while every other guard holds. */
    private volatile boolean grantEnded;
    /** Whether intake's capture admits the asker; false refuses an edit. */
    private volatile boolean capturing = true;

    @BeforeEach
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-attempt-" + UUID.randomUUID()))
                .getId());
        account = linkedAccount();
        authorization = mock(MentorAuthorization.class);
        when(authorization.captureSlack(any(), any(), any())).thenAnswer(call -> {
            if (!capturing) return new MentorAuthorization.Capture.Refused();
            VerifiedActor actor = call.getArgument(0);
            Binding where = call.getArgument(1);
            return new MentorAuthorization.Capture.Stamped(new ScopeStamp(
                    Objects.requireNonNull(actor.linkedAccountId()),
                    3,
                    5,
                    7,
                    new AuthorityScope.Slack(where.workspaceId(), where.connectionId(), 13, actor.nativeActorId())));
        });
        when(authorization.recheck(any(), any())).thenAnswer(call -> recheck());
        personalDecision = new PersonalAdmission.Admitted(personal(account));
        personalAdmission = mock(PersonalModelAdmission.class);
        when(personalAdmission.admit(anyLong())).thenAnswer(call -> personalDecision);
        when(personalAdmission.authorizeResult(any())).thenAnswer(call -> resultAuthority);
        intake = new MentorIntake(
                rows,
                removals,
                owners,
                authorization,
                mock(MentorEffects.class),
                mock(MentorTeamAttempts.class),
                Clock.systemUTC());
        attempts = wiring(authorization, store(), List.of());
    }

    /** The runtime with this test's ports and request kind rules, on the server's own repositories and fences. */
    private MentorAttempts wiring(
            MentorAuthorization authority, MentorSourceEvidence evidence, List<MentorRequestKindRules> kinds) {
        return new MentorAttempts(
                attemptRows,
                copies,
                workspaceLocks,
                removals,
                owners,
                authority,
                evidence,
                kinds,
                signals,
                exhausted,
                endings);
    }

    /** The Slack store's evidence port as the server wires it, for this test's own fence. */
    private MentorSourceEvidence store() {
        return sourceEvidence;
    }

    /** T11: after a crash that followed intake, the queued attempt is leased once, however many replicas try. */
    @Test
    void shouldLeaseTheQueuedAttemptOnceWhenTwoReplicasClaimAfterIntake() {
        UUID request = ask(message());
        var barrier = new CyclicBarrier(2);
        List<CompletableFuture<List<AttemptLease>>> replicas = List.of(1, 2).stream()
                .map(replica -> CompletableFuture.supplyAsync(() -> {
                    await(barrier);
                    return claim(WorkClass.INTERACTIVE, 1);
                }))
                .toList();

        assertThat(replicas.stream().mapToInt(replica -> replica.join().size()).sum())
                .isEqualTo(1);
        assertThat(attempt(request))
                .containsEntry("state", "LEASED")
                .containsEntry("claims", 1)
                .containsEntry("lease_epoch", 1L);
        assertThat(requestState(request)).isEqualTo("RUNNING");
    }

    /** T13b: a lapsed lease is taken again under a new epoch and token, and its old holder can neither renew nor call. */
    @Test
    void shouldFailTheOldHolderWhenAReclaimTakesALapsedLease() {
        UUID request = ask(message());
        AttemptLease first = claimOne(WorkClass.INTERACTIVE);
        prepare(first);
        lapse(first);

        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        assertThat(second.attemptId()).isEqualTo(first.attemptId());
        assertThat(second.leaseEpoch()).isEqualTo(2);
        assertThat(second.leaseToken()).isNotEqualTo(first.leaseToken());
        observe(second);

        assertThat(renew(first, LEASE)).isFalse();
        assertThat(current(credential(first))).isFalse();
        assertThat(current(credential(second))).isTrue();
        assertThat(attempt(request)).containsEntry("claims", 2);
    }

    @Test
    void shouldReadThePersonalPacketOnlyForTheHolderOfTheCurrentLease() {
        ask(message());
        var rules = spy(messageRules(currentBasis(true)));
        var wiring = wiring(authorization, store(), List.of(rules));
        AttemptLease held = claimOne(WorkClass.INTERACTIVE);

        assertThat(prepare(wiring, withClaim(held, held.leaseEpoch(), UUID.randomUUID())))
                .isInstanceOf(PrepareResult.Lost.class);
        assertThat(prepare(wiring, withClaim(held, held.leaseEpoch() + 1, held.leaseToken())))
                .isInstanceOf(PrepareResult.Lost.class);
        verify(rules, never()).packetItems(any(), any());

        assertThat(prepare(wiring, held)).isInstanceOf(PrepareResult.Prepared.class);
        verify(rules).packetItems(any(), any());
    }

    private static AttemptLease withClaim(AttemptLease lease, long epoch, UUID token) {
        return new AttemptLease(
                lease.accountId(),
                lease.attemptId(),
                lease.requestId(),
                lease.requestVersion(),
                lease.workClass(),
                epoch,
                token,
                lease.leasedUntil(),
                lease.last());
    }

    @Test
    void shouldEndReclaimsWhenTheAttemptHasHadAllItsClaims() {
        ask(message());
        for (int claim = 1; claim <= MentorAttempt.MAX_CLAIMS; claim++) lapse(claimOne(WorkClass.INTERACTIVE));

        assertThat(claim(WorkClass.INTERACTIVE, 1)).isEmpty();
    }

    @Test
    void shouldRefuseAClaimWhoseLeaseWouldAlreadyBeOver() {
        assertThatThrownBy(() -> attempts.claim(account, WorkClass.INTERACTIVE, 1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** A claim with room left never takes a lease that still runs. */
    @Test
    void shouldSkipALiveLeaseWhenTheAccountHasRoomForAnother() {
        UUID request = ask(message());
        AttemptLease held = claimOne(WorkClass.INTERACTIVE);

        assertThat(claim(WorkClass.INTERACTIVE, 2)).isEmpty();
        assertThat(attempt(request))
                .containsEntry("claims", 1)
                .containsEntry("lease_epoch", held.leaseEpoch())
                .containsEntry("lease_token", held.leaseToken());
    }

    /** A newer version replaces the older attempt: the next claim ends it unless a lease still holds it. */
    @Test
    void shouldEndAReplacedAttemptAsStaleWhenTheNextClaimRunsUnlessALeaseHoldsIt() {
        String lapsed = message();
        String held = message();
        String queued = message();
        UUID lapsedRequest = ask(lapsed);
        UUID heldRequest = ask(held);
        claim(WorkClass.INTERACTIVE, 2).stream()
                .filter(lease -> lease.requestId().equals(lapsedRequest))
                .forEach(this::lapse);
        UUID queuedRequest = ask(queued);
        for (String message : List.of(lapsed, held, queued)) {
            admit(IngressKind.MESSAGE_EDITED, "x" + message, message, "1700000000.000200");
        }

        assertThat(claim(WorkClass.INTERACTIVE, 1))
                .singleElement()
                .extracting(AttemptLease::requestVersion)
                .isEqualTo(2);
        for (UUID replaced : List.of(lapsedRequest, queuedRequest)) {
            assertThat(attempt(replaced, 1))
                    .containsEntry("state", "ENDED")
                    .containsEntry("end_reason", "VERSION_STALE");
            assertThat(attempt(replaced, 1).get("ended_at")).isNotNull();
        }
        assertThat(attempt(heldRequest, 1)).containsEntry("state", "LEASED");
        assertThat(attempt(heldRequest, 1).get("end_reason")).isNull();
    }

    /** Own: an account runs at most two leases, and background work never takes the one a question needs. */
    @Test
    void shouldKeepALeaseForAQuestionWhenBackgroundWorkIsDue() {
        List<UUID> requests = List.of(ask(message()), ask(message()), ask(message()), ask(message()));
        for (UUID background : requests.subList(0, 3)) {
            owner.update("UPDATE mentor_attempt SET work_class = 'BACKGROUND' WHERE request_id = ?", background);
        }

        assertThat(claim(WorkClass.BACKGROUND, 5)).hasSize(1);
        assertThat(claim(WorkClass.INTERACTIVE, 5))
                .extracting(AttemptLease::requestId)
                .containsExactly(requests.get(3));
        assertThat(claim(WorkClass.BACKGROUND, 5)).isEmpty();
    }

    /**
     * ADR 0160, amendment of 2026-12-14, item 1: a review's feedback for the work waits for none of its author's own
     * questions, and takes no lease from them. Two questions and one background attempt run here at once, which is more
     * than the account's own limit.
     */
    @Test
    void shouldClaimAReviewWhileItsAuthorsOwnAttemptsTakeEveryLease() {
        var author = MentorReviewFixture.member(owner, workspaces, accounts, identities, providers);
        account = author.account();
        List<UUID> questions = List.of(ask(message()), ask(message()), ask(message()));
        for (UUID question : questions) {
            owner.update("""
                    UPDATE mentor_attempt SET state = 'LEASED', lease_epoch = 1, lease_token = gen_random_uuid(),
                        claims = 1, leased_until = clock_timestamp() + interval '2 minutes',
                        work_class = CASE WHEN request_id = ? THEN 'BACKGROUND' ELSE work_class END
                    WHERE request_id = ?
                    """, questions.getLast(), question);
        }
        author.event(author.sealed("MENTOR"), "now()");
        assertThat(reviewIntake.admit(account, 20)).isOne();

        assertThat(reviewIntake.due(10_000)).contains(account);
        assertThat(claim(WorkClass.INTERACTIVE, 1)).isEmpty();
        assertThat(claimReview()).hasSize(1);

        owner.update(
                "UPDATE mentor_attempt SET leased_until = clock_timestamp() - interval '1 second' WHERE request_id = ?",
                questions.getFirst());
        owner.update(
                "UPDATE mentor_attempt SET leased_until = clock_timestamp() - interval '1 second' WHERE request_id = ?",
                questions.getLast());
        assertThat(claim(WorkClass.INTERACTIVE, 1))
                .as("a running review leaves the person's leases free")
                .extracting(AttemptLease::requestId)
                .containsExactly(questions.getFirst());
    }

    private List<AttemptLease> claimReview() {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, LEASE)));
    }

    /** Own: two replicas that claim for one account at once never run more than its two leases. */
    @Test
    void shouldNeverLeaseMoreThanTheAccountsLimitWhenTwoReplicasClaimAtOnce() {
        for (int question = 0; question < 4; question++) ask(message());
        var barrier = new CyclicBarrier(2);
        List<CompletableFuture<List<AttemptLease>>> replicas = List.of(1, 2).stream()
                .map(replica -> CompletableFuture.supplyAsync(() -> {
                    await(barrier);
                    return claim(WorkClass.INTERACTIVE, 2);
                }))
                .toList();
        replicas.forEach(CompletableFuture::join);

        assertThat(claim(WorkClass.INTERACTIVE, 2)).isEmpty();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_attempt WHERE account_id = ? AND state = 'LEASED'",
                        Long.class,
                        account))
                .isEqualTo((long) MentorAttempts.OWNER_LEASES);
    }

    /** Fence: the credential must match the held claim and its frozen route, and the request's authority still holds. */
    @Test
    void shouldAdmitADispatchOnlyForTheHeldClaimOnItsFrozenRoute() {
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        AttemptCredential held = credential(lease);
        assertThat(current(held)).isTrue();

        List<Function<AttemptCredential, AttemptCredential>> wrong = List.of(
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        ModelCatalog.INSTANCE,
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        linkedAccount(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        c.catalog(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch() + 1,
                        c.leaseToken(),
                        c.catalog(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        UUID.randomUUID(),
                        c.catalog(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        c.catalog(),
                        MODEL + 1,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        c.catalog(),
                        MODEL,
                        CONNECTION + 1,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        c.catalog(),
                        MODEL,
                        CONNECTION,
                        PayerKind.PERSONAL_PURSE,
                        null),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        c.catalog(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        workspace + 1));
        for (var change : wrong) assertThat(current(change.apply(held))).isFalse();
    }

    @Test
    void shouldRefuseADispatchWhenTheLeaseTheRequestOrTheObservationNoLongerHolds() {
        String message = message();
        ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        AttemptCredential held = credential(lease);

        assertThat(current(held)).as("no observation bound").isFalse();
        observe(lease);
        assertThat(current(held)).isTrue();
        authorized = false;
        assertThat(current(held)).as("revoked").isFalse();
        authorized = true;
        owner.update(
                "UPDATE mentor_attempt SET observed_at = clock_timestamp() - interval '2 minutes' WHERE id = ?",
                lease.attemptId());
        assertThat(current(held)).as("stale observation").isFalse();
        owner.update(
                "UPDATE mentor_attempt SET observed_epoch = observed_epoch - 1, observed_at = clock_timestamp()"
                        + " WHERE id = ?",
                lease.attemptId());
        assertThat(current(held)).as("observation of another epoch").isFalse();
        observe(lease);
        owner.update(
                "UPDATE mentor_attempt SET deadline = clock_timestamp() - interval '1 second' WHERE id = ?",
                lease.attemptId());
        assertThat(current(held)).as("past the work deadline").isFalse();
        owner.update(
                "UPDATE mentor_attempt SET deadline = clock_timestamp() + interval '5 minutes' WHERE id = ?",
                lease.attemptId());
        assertThat(current(held)).isTrue();
        owner.update(
                "UPDATE mentor_request SET deadline = clock_timestamp() - interval '1 second' WHERE id = ?",
                lease.requestId());
        assertThat(current(held)).as("past the request deadline").isFalse();
        owner.update(
                "UPDATE mentor_request SET deadline = clock_timestamp() + interval '1 hour' WHERE id = ?",
                lease.requestId());
        lapse(lease);
        assertThat(current(held)).as("the lease lapsed").isFalse();
        owner.update(
                "UPDATE mentor_attempt SET leased_until = clock_timestamp() + interval '2 minutes' WHERE id = ?",
                lease.attemptId());
        assertThat(current(held)).isTrue();

        admit(IngressKind.MESSAGE_EDITED, "e9", message, "1700000009.000100");
        assertThat(current(held)).as("the version moved").isFalse();
        assertThat(renew(lease, LEASE)).as("the version moved").isFalse();
    }

    /**
     * Follow-up 7: a question's attempt, and the attempt that answers its edit, end their work by the request's deadline.
     * A held lease therefore never sees an expired request, which the commit relies on. The review intake's attempt
     * takes the request's deadline itself ({@code MentorReviewIntakeIntegrationTest}).
     */
    @Test
    void shouldQueueEveryAttemptOfAQuestionWithinItsRequestsDeadline() {
        String message = message();
        UUID request = ask(message);
        admit(IngressKind.MESSAGE_EDITED, "d" + message, message, "1700000009.000100");

        assertThat(owner.queryForList(
                        "SELECT a.deadline <= r.deadline FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id"
                                + " WHERE a.request_id = ?",
                        Boolean.class,
                        request))
                .as("the question's attempt and the edit's")
                .hasSize(2)
                .containsOnly(true);
    }

    /**
     * A delete that intake never admitted, because its retries ran out while the request was held, still refuses: the
     * Slack store's tombstone is read before each dispatch.
     */
    @Test
    void shouldRefuseADispatchWhenTheSlackStoreShowsTheQuestionDeleted() throws SQLException {
        container = "C" + binding;
        String message = message();
        ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        AttemptCredential held = credential(lease);
        assertThat(current(held))
                .as("the store has no row: no tombstone to refuse on")
                .isTrue();

        tombstoneInSlackStore(message);
        assertThat(current(held)).as("the Slack store tombstoned the question").isFalse();
        assertThat(owner.queryForObject(
                        "SELECT state FROM mentor_source WHERE native_message_id = ?", String.class, message))
                .as("intake never saw the delete")
                .isEqualTo("LIVE");
    }

    /**
     * A DM is never in the Slack store, so a deleted DM has no tombstone, and intake may never have seen its delete.
     * The fresh observation, which reads the message from Slack, is then the only witness: without one bound at this
     * epoch and at most 60 seconds old, a DM question gets no dispatch.
     */
    @Test
    void shouldRefuseADispatchForADirectMessageWithoutAFreshObservation() {
        String message = message();
        ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        AttemptCredential held = credential(lease);
        assertThat(owner.queryForObject("""
                        SELECT r.audience_container_id = 'D' || r.audience_connection_id AND r.audience_thread_root IS NULL
                            AND s.state = 'LIVE'
                        FROM mentor_request r JOIN mentor_source s ON s.id = r.source_id WHERE r.id = ?
                        """, Boolean.class, lease.requestId()))
                .as("a live DM question at the top level")
                .isTrue();
        assertThat(owner.queryForObject("SELECT count(*) FROM slack_message WHERE slack_ts = ?", Long.class, message))
                .as("no Slack store row for the DM")
                .isZero();

        assertThat(current(held)).as("no observation").isFalse();
        observe(lease);
        owner.update(
                "UPDATE mentor_attempt SET observed_at = clock_timestamp() - interval '61 seconds' WHERE id = ?",
                lease.attemptId());
        assertThat(current(held)).as("an observation older than 60 seconds").isFalse();
        owner.update(
                "UPDATE mentor_attempt SET observed_at = clock_timestamp() + interval '30 seconds' WHERE id = ?",
                lease.attemptId());
        assertThat(current(held))
                .as("an observation stamped after the database clock")
                .isFalse();
        observe(lease);
        assertThat(current(held)).as("a fresh observation of the DM").isTrue();
    }

    /** Only a Slack question has its dispatch checks: any other transport refuses until its own checks land. */
    @Test
    void shouldRefuseADispatchForAQuestionOnAnotherTransportThanSlack() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        assertThat(current(credential(lease))).isTrue();

        owner.update("UPDATE mentor_request SET audience_transport = 'APP' WHERE id = ?", request);
        assertThat(current(credential(lease))).isFalse();
    }

    @Test
    void shouldRefuseADispatchAndARenewWhenTheOwnerStopsTheRequest() {
        String message = message();
        ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);

        admit(IngressKind.CONTROL_STOP, "e8", message, "1700000000.000100");
        assertThat(current(credential(lease))).isFalse();
        assertThat(renew(lease, LEASE)).isFalse();
    }

    @Test
    void shouldRefuseSlackDispatchWhenTheLeaseLapsesDuringTheWaitForTheAttempt() throws Exception {
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        AttemptCredential credential = credential(lease);
        assertThat(current(credential)).isTrue();

        MentorAttemptLeaseWait.assertRefused(owner, lease.attemptId(), "Slack dispatch", () -> current(credential));
    }

    /** A personal credential holds only for its own claim while the lease runs: a lapse, a reclaim and a Stop end it. */
    @Test
    void shouldHoldAPersonalCredentialOnlyUntilItsLeaseLapsesIsReclaimedOrItsRequestStops() {
        String message = message();
        ask(message);
        AttemptLease first = claimOne(WorkClass.INTERACTIVE);
        freezePersonal(first);
        assertThat(isCurrent(personal(first))).isTrue();
        assertThat(isCurrent(personal(first.accountId(), first, UUID.randomUUID())))
                .as("another token")
                .isFalse();
        assertThat(isCurrent(personal(first.accountId() + 1, first, first.leaseToken())))
                .as("another account")
                .isFalse();

        lapse(first);
        assertThat(isCurrent(personal(first))).as("a lapsed lease").isFalse();
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        assertThat(isCurrent(personal(first))).as("the claim before a reclaim").isFalse();
        assertThat(isCurrent(personal(second))).isTrue();

        admit(IngressKind.CONTROL_STOP, "e8", message, "1700000000.000100");
        assertThat(isCurrent(personal(second))).as("a stopped request").isFalse();
        assertThat(attempt(second.requestId())).containsEntry("state", "LEASED");
    }

    /** A settled request, a newer version of the question, or an expired request ends a personal credential too. */
    @Test
    void shouldRefuseAPersonalCredentialWhoseRequestSettledMovedOnOrExpired() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        freezePersonal(lease);
        assertThat(isCurrent(personal(lease))).isTrue();

        owner.update("UPDATE mentor_request SET state = 'ANSWERED' WHERE id = ?", request);
        assertThat(isCurrent(personal(lease))).as("a settled request").isFalse();
        owner.update("UPDATE mentor_request SET state = 'RUNNING' WHERE id = ?", request);
        assertThat(isCurrent(personal(lease))).isTrue();

        owner.update("UPDATE mentor_request SET version = version + 1 WHERE id = ?", request);
        assertThat(isCurrent(personal(lease)))
                .as("the old version of an edited question")
                .isFalse();
        owner.update("UPDATE mentor_request SET version = version - 1 WHERE id = ?", request);
        assertThat(isCurrent(personal(lease))).isTrue();

        owner.update(
                "UPDATE mentor_request SET deadline = clock_timestamp() - interval '1 second' WHERE id = ?", request);
        assertThat(isCurrent(personal(lease))).as("an expired request").isFalse();
    }

    /**
     * A personal credential holds only for an attempt that runs on exactly its frozen personal route, so the person's
     * purse never pays for a workspace's attempt or for a route that admission did not freeze for this attempt.
     */
    @Test
    void shouldRefuseAPersonalCredentialForAnAttemptThatRunsOnAnotherRoute() {
        ask(message());
        AttemptLease unfrozen = claimOne(WorkClass.INTERACTIVE);
        assertThat(isCurrent(personal(unfrozen)))
                .as("an attempt with no frozen route")
                .isFalse();
        prepare(unfrozen);
        assertThat(isCurrent(personal(unfrozen)))
                .as("an attempt that a workspace pays for")
                .isFalse();

        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        freezePersonal(lease);
        PersonalRoute frozen = route(lease.accountId());
        assertThat(isCurrent(personal(lease, frozen))).isTrue();

        assertThat(isCurrent(personal(lease, with(frozen, frozen.accountId() + 1, MODEL, CONNECTION, CLOUD, 1, 4_096))))
                .as("another account's route")
                .isFalse();
        assertThat(isCurrent(personal(lease, with(frozen, frozen.accountId(), MODEL + 1, CONNECTION, CLOUD, 1, 4_096))))
                .as("another model")
                .isFalse();
        assertThat(isCurrent(personal(lease, with(frozen, frozen.accountId(), MODEL, CONNECTION + 1, CLOUD, 1, 4_096))))
                .as("another connection")
                .isFalse();
        assertThat(isCurrent(personal(
                        lease,
                        with(frozen, frozen.accountId(), MODEL, CONNECTION, DataHandlingTier.IN_HOUSE, 1, 4_096))))
                .as("another tier")
                .isFalse();
        assertThat(isCurrent(personal(lease, with(frozen, frozen.accountId(), MODEL, CONNECTION, CLOUD, 2, 4_096))))
                .as("another price row")
                .isFalse();
        assertThat(isCurrent(personal(
                        lease, new PersonalRoute(frozen.accountId(), MODEL, CONNECTION, CLOUD, 1, 64_000, 4_096))))
                .as("another context window")
                .isFalse();
        assertThat(isCurrent(personal(lease, with(frozen, frozen.accountId(), MODEL, CONNECTION, CLOUD, 1, 2_048))))
                .as("another output limit")
                .isFalse();

        // Every personal term stays frozen: only the payer differs, so this row isolates the payer check.
        owner.update(
                "UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_model_catalog = 'WORKSPACE', route_workspace_id = ? WHERE id = ?",
                workspace,
                lease.attemptId());
        assertThat(isCurrent(personal(lease, frozen)))
                .as("the same terms, paid by a workspace")
                .isFalse();
    }

    /** The real grant on a real lease: the attempt's own frozen personal route is granted, and one call is held. */
    @Test
    void shouldGrantAPersonalCallOnTheAttemptsOwnFrozenPersonalRoute() {
        PersonalRoute admitted = personalPurseReady();
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        freezeOn(lease, admitted);

        assertThat(serverAdmission.grant(personal(lease, admitted), BigDecimal.ONE, null))
                .isInstanceOf(PersonalGrant.Granted.class);
        assertThat(personalCalls(lease)).isEqualTo(1);
    }

    /**
     * A Slack DM attempt is the person's own, but a workspace pays for it: a credential that names a personal route for
     * it is refused before the purse holds anything.
     */
    @Test
    void shouldRefuseAPersonalGrantForAnAttemptThatAWorkspacePaysFor() {
        PersonalRoute admitted = personalPurseReady();
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        freezeOn(lease, admitted);
        owner.update(
                "UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_model_catalog = 'WORKSPACE', route_workspace_id = ? WHERE id = ?",
                workspace,
                lease.attemptId());

        assertThat(serverAdmission.grant(personal(lease, admitted), BigDecimal.ONE, null))
                .isEqualTo(new PersonalGrant.Refused(PersonalGrant.Reason.STALE_ATTEMPT));
        assertThat(personalCalls(lease)).isZero();
    }

    /**
     * After a reassignment, a route admitted for the new model is not the attempt's frozen route, so it is refused; the
     * frozen route itself stops at the operator's change.
     */
    @Test
    void shouldRefuseAPersonalGrantOnAReassignedRoute() {
        PersonalRoute admitted = personalPurseReady();
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        freezeOn(lease, admitted);
        assignCloud(personalModel());
        PersonalRoute reassigned = admitted();
        assertThat(reassigned.modelId()).isNotEqualTo(admitted.modelId());

        assertThat(serverAdmission.grant(personal(lease, reassigned), BigDecimal.ONE, null))
                .isEqualTo(new PersonalGrant.Refused(PersonalGrant.Reason.STALE_ATTEMPT));
        assertThat(serverAdmission.grant(personal(lease, admitted), BigDecimal.ONE, null))
                .isEqualTo(new PersonalGrant.Refused(PersonalGrant.Reason.OPERATOR_STOPPED));
        assertThat(personalCalls(lease)).isZero();
    }

    /**
     * A person's question that holds its lease, a pool permit and its dispatch grant is sent once, and its cost is
     * measured once on the personal purse, with the attempt and its lease epoch as the source.
     */
    @Test
    void shouldSendAGrantedPersonalCallOnceAndBillItToThePersonalPurse() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);

        assertThat(askTheModel(personal(lease, route)))
                .isEqualTo(new ReviewModelCalls.Answer.Called(ARGUMENTS, "mentor"));

        assertThat(providerCalls).hasValue(1);
        assertThat(personalCalls(lease)).isEqualTo(1);
        var row = personalCall(lease, lease.leaseEpoch());
        assertThat(row)
                .containsEntry("call_state", "ENDED")
                .containsEntry("source_type", "PERSONAL_CONVERSATION")
                .containsEntry("funding_source", "INSTANCE")
                .containsEntry("payer_account_id", account)
                .containsEntry("input_tokens", 12L)
                .containsEntry("output_tokens", 3L);
        assertThat(row.get("workspace_id")).isNull();
        assertThat((BigDecimal) row.get("cost_usd")).isEqualByComparingTo("0.000015");
    }

    /** A Stop ends the lease, so the next call is refused before any byte leaves, and the purse holds nothing. */
    @Test
    void shouldSendNoPersonalCallWhenTheOwnerStopsTheQuestion() {
        PersonalRoute route = personalPurseReady();
        String message = message();
        AttemptLease lease = personalAttempt(ask(message), route);
        admit(IngressKind.CONTROL_STOP, "e8", message, "1700000000.000100");

        assertNotSent(
                lease, askTheModel(personal(lease, route)), new ReviewModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
    }

    /** A lapsed lease sends no call. */
    @Test
    void shouldSendNoPersonalCallWhenTheLeaseLapsed() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        lapse(lease);

        assertNotSent(
                lease, askTheModel(personal(lease, route)), new ReviewModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
    }

    /** Without the AI Mentor's lease check no lease holds, so this runtime sends no personal call. */
    @Test
    void shouldSendNoPersonalCallWithoutTheLeaseCheck() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);

        assertNotSent(
                lease,
                askTheModel(new StaticListableBeanFactory(), personal(lease, route)),
                new ReviewModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
    }

    /** A pool that stays full until the call's deadline sends nothing and holds nothing; a later claim asks again. */
    @Test
    void shouldSendNoPersonalCallWhenThePoolStaysFull() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        poolHasRoom = false;

        assertNotSent(
                lease, askTheModel(personal(lease, route)), new ReviewModelCalls.Answer.Refused("CAPACITY", false));
    }

    /** A withdrawn consent stops the dispatch grant, which names its reason; nothing is sent or held. */
    @Test
    void shouldSendNoPersonalCallWhenTheDispatchGrantRefusesIt() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        owner.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);

        assertNotSent(
                lease,
                askTheModel(personal(lease, route)),
                new ReviewModelCalls.Answer.Refused("PERSONAL_CONSENT_CHANGED", true));
    }

    /**
     * Once an earlier call holds the account's whole share, the next call's bound does not fit: the dispatch grant
     * refuses it, it is not sent, and the purse holds only the earlier call.
     */
    @Test
    void shouldSendNoPersonalCallWhenTheAccountsShareIsSpent() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        owner.update("UPDATE llm_budget SET account_limit_usd = 0.01 WHERE purse = 'PERSONAL'");
        try {
            assertThat(serverAdmission.grant(personal(lease, route), new BigDecimal("0.01"), null))
                    .isInstanceOf(PersonalGrant.Granted.class);

            assertThat(askTheModel(personal(lease, route)))
                    .isEqualTo(new ReviewModelCalls.Answer.Refused("PERSONAL_CAPACITY", true));
            assertThat(providerCalls).hasValue(0);
            assertThat(personalCalls(lease)).as("only the earlier call").isEqualTo(1);
        } finally {
            owner.update("UPDATE llm_budget SET account_limit_usd = 50 WHERE purse = 'PERSONAL'");
        }
    }

    /**
     * After a reclaim, the old holder's call is refused, and the new holder's call opens its own row under the new lease
     * epoch: it never reuses the earlier call's grant.
     */
    @Test
    void shouldBillAReclaimedAttemptsCallUnderItsNewLeaseEpoch() {
        PersonalRoute route = personalPurseReady();
        AttemptLease first = personalAttempt(ask(message()), route);
        assertThat(askTheModel(personal(first, route))).isInstanceOf(ReviewModelCalls.Answer.Called.class);
        lapse(first);
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        assertThat(second.attemptId()).isEqualTo(first.attemptId());
        assertThat(second.leaseEpoch()).isGreaterThan(first.leaseEpoch());
        freezeOn(second, route);

        assertThat(askTheModel(personal(first, route)))
                .as("the old holder's call")
                .isEqualTo(new ReviewModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
        assertThat(askTheModel(personal(second, route))).isInstanceOf(ReviewModelCalls.Answer.Called.class);

        assertThat(providerCalls).hasValue(2);
        assertThat(personalCalls(first)).isEqualTo(2);
        assertThat(personalCall(first, first.leaseEpoch()).get("id"))
                .isNotEqualTo(personalCall(second, second.leaseEpoch()).get("id"));
        assertThat(personalCall(second, second.leaseEpoch())).containsEntry("call_state", "ENDED");
    }

    /**
     * A provider that asks for a short wait gets the call once. The gateway absorbs such an answer for a review's call;
     * a person's call is answered as refused for now, and its row ends without a cost. Asking again is the caller's
     * decision.
     */
    @Test
    void shouldSendAThrottledPersonalCallOnlyOnce() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        providerAnswer = HttpStatus.TOO_MANY_REQUESTS;

        assertThat(askTheModel(personal(lease, route)))
                .isInstanceOfSatisfying(
                        ReviewModelCalls.Answer.Refused.class,
                        refused -> assertThat(refused.ended()).isFalse());
        // Without this pause, no call would ask again, so one call would prove nothing.
        verify(pool).coolDown(anyLong(), eq(1L));
        assertThat(providerCalls).hasValue(1);
        assertThat(personalCall(lease, lease.leaseEpoch()))
                .containsEntry("call_state", "ENDED")
                .containsEntry("output_tokens", 0L);
    }

    /**
     * A lease that lapses while the check waits for the attempt row is not current. Another transaction holds the row and
     * then ends without changing it, as a prepare that finds the lease lapsed does. PostgreSQL rechecks a row lock's
     * conditions only on a row that changed while it waited, so the check must read the time after the lock.
     */
    @Test
    void shouldRefuseAPersonalCredentialWhoseLeaseLapsedWhileTheCheckWaitedForTheAttempt() throws Exception {
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        freezePersonal(lease);
        owner.update(
                "UPDATE mentor_attempt SET leased_until = clock_timestamp() + interval '2 seconds' WHERE id = ?",
                lease.attemptId());
        var administrator = PostgreSQLTestContainer.administrator();
        try (var holder = DriverManager.getConnection(
                administrator.jdbcUrl(), administrator.username(), administrator.password())) {
            holder.setAutoCommit(false);
            var hold = new JdbcTemplate(new SingleConnectionDataSource(holder, true));
            hold.execute("SET LOCAL search_path TO " + owner.queryForObject("SELECT current_schema()", String.class));
            hold.queryForList("SELECT id FROM mentor_attempt WHERE id = ? FOR UPDATE", lease.attemptId());

            CompletableFuture<Boolean> check = CompletableFuture.supplyAsync(() -> isCurrent(personal(lease)));
            // The first waiter for a row holds the row's tuple lock and waits for the holder's transaction.
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject("""
                    SELECT count(*) > 0 FROM pg_locks w
                    JOIN pg_locks t ON t.pid = w.pid AND t.locktype = 'tuple' AND t.relation = 'mentor_attempt'::regclass
                    WHERE NOT w.granted
                    """, Boolean.class)));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT leased_until <= clock_timestamp() FROM mentor_attempt WHERE id = ?",
                            Boolean.class,
                            lease.attemptId())));
            holder.commit();

            assertThat(check.get(30, TimeUnit.SECONDS)).isFalse();
        }
    }

    /** An edit that authority refused keeps the version, so the admitted revision refuses until an admitted edit. */
    @Test
    void shouldRefuseADispatchAndARenewAfterAnUnauthorizedEditUntilAnAuthorizedEditAdmitsTheText() {
        String message = message();
        UUID request = ask(message);
        AttemptLease first = claimOne(WorkClass.INTERACTIVE);
        prepare(first);
        observe(first);
        assertThat(current(credential(first))).isTrue();

        capturing = false;
        admit(IngressKind.MESSAGE_EDITED, "u" + message, message, "1700000000.000200");
        assertThat(owner.queryForMap("SELECT version, delivery_fence FROM mentor_request WHERE id = ?", request))
                .containsEntry("version", 1)
                .containsEntry("delivery_fence", "SOURCE_EDITED");
        assertThat(current(credential(first)))
                .as("the lease on the text before the refused edit")
                .isFalse();
        assertThat(renew(first, LEASE)).isFalse();

        capturing = true;
        admit(IngressKind.MESSAGE_EDITED, "a" + message, message, "1700000000.000300");
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        assertThat(second.requestVersion()).isEqualTo(2);
        prepare(second);
        observe(second);
        assertThat(current(credential(second)))
                .as("the lease on the admitted edit")
                .isTrue();
        assertThat(current(credential(first))).isFalse();
    }

    /** A source that is no longer live refuses, even while its request still is. */
    @Test
    void shouldRefuseADispatchWhenTheSourceIsNoLongerLive() {
        String message = message();
        ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        assertThat(current(credential(lease))).isTrue();

        owner.update("UPDATE mentor_source SET state = 'DELETED' WHERE native_message_id = ?", message);
        assertThat(requestState(lease.requestId())).isEqualTo("RUNNING");
        assertThat(current(credential(lease))).isFalse();
    }

    /** The observation must be of the asker, at the reader epoch of the request's scope. */
    @Test
    void shouldRefuseADispatchWhoseObservationIsOfAnotherReaderEpochOrDoesNotIncludeTheAsker() {
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        assertThat(current(credential(lease))).isTrue();

        owner.update("UPDATE mentor_attempt SET observed_reader_epoch = 6 WHERE id = ?", lease.attemptId());
        assertThat(current(credential(lease))).as("another reader epoch").isFalse();
        observe(lease);
        owner.update(
                "UPDATE mentor_attempt SET observed_readers = ARRAY['U-someone-else'] WHERE id = ?", lease.attemptId());
        assertThat(current(credential(lease))).as("readers without the asker").isFalse();
        observe(lease);
        assertThat(current(credential(lease))).isTrue();
    }

    /** Renew: a lease never runs past the attempt's work deadline, and a lapsed lease cannot be renewed. */
    @Test
    void shouldCapARenewAtTheWorkDeadlineAndRefuseItAfterTheLeaseLapsed() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        owner.update(
                "UPDATE mentor_attempt SET deadline = clock_timestamp() + interval '5 seconds' WHERE id = ?",
                lease.attemptId());

        assertThat(renew(lease, Duration.ofMinutes(10))).isTrue();
        assertThat(owner.queryForObject(
                        "SELECT leased_until <= deadline FROM mentor_attempt WHERE id = ?",
                        Boolean.class,
                        lease.attemptId()))
                .isTrue();
        lapse(lease);
        assertThat(renew(lease, LEASE)).isFalse();
        assertThat(requestState(request)).isEqualTo("RUNNING");
    }

    @Test
    void shouldRefuseRenewalWhenTheLeaseLapsesDuringTheWaitForTheAttempt() throws Exception {
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        assertThat(renew(lease, LEASE)).isTrue();

        MentorAttemptLeaseWait.assertRefused(owner, lease.attemptId(), "renewal", () -> renew(lease, LEASE));
    }

    /**
     * A renew-shaped write extends the last claim's lapsed lease and commits after the control pass read the lapse
     * without a lock. The pass reads the request's rule again under the request lock, so the extended lease runs on.
     */
    @Test
    void shouldKeepALeaseThatWasExtendedWhileTheControlPassReadItsLapse() throws Exception {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);

        var controlled = MentorAttemptLeaseWait.controlAfterExtension(owner, request, lease.attemptId(), seen -> {
            var pass = new MentorAttempts(
                    MentorAttemptLeaseWait.watched(MentorAttemptRepository.class, attemptRows, seen),
                    copies,
                    workspaceLocks,
                    removals,
                    owners,
                    authorization,
                    store(),
                    List.of(),
                    signals,
                    exhausted,
                    endings);
            return Objects.requireNonNull(new TransactionTemplate(transactions)
                    .execute(status -> pass.control(account, MentorRequest.Kind.MESSAGE, 10)));
        });

        assertThat(controlled.seen().candidates(MentorAttemptRepository.Overdue.class))
                .as("the pass read the lapse without a lock")
                .extracting(MentorAttemptRepository.Overdue::getRequest, MentorAttemptRepository.Overdue::getReason)
                .containsExactly(tuple(request, "ATTEMPTS_EXHAUSTED"));
        assertThat(controlled.seen().rechecks())
                .as("the pass read the rule again under the request lock")
                .isOne();
        assertThat(controlled.settled()).isZero();
        assertThat(attempt(request)).containsEntry("state", "LEASED");
        assertThat(owner.queryForObject(
                        "SELECT leased_until FROM mentor_attempt WHERE id = ?", Timestamp.class, lease.attemptId()))
                .as("the extended lease")
                .isEqualTo(controlled.extendedUntil());
        assertThat(requestState(request)).isEqualTo("RUNNING");
    }

    /**
     * An unauthorized edit that intake admits while the fence waits on it (review of #5486 at 2daee75da5). A fence
     * that read the source's revision without a lock rechecked the updated request against the source row of its own
     * snapshot, from before the edit, and passed. The fence now holds the source first, so it reads the edit.
     */
    @Test
    void shouldRefuseADispatchThatWaitedWhileAnUnauthorizedEditCommitted() throws Exception {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        assertThat(current(credential(lease))).isTrue();

        capturing = false;
        var edited = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        var edit =
                CompletableFuture.runAsync(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    var _ = intake.admit(
                            envelope(IngressKind.MESSAGE_EDITED, "u" + message, message, "1700000000.000200"),
                            Producer.MENTOR);
                    edited.countDown();
                    awaitLatch(commit);
                }));
        assertThat(edited.await(30, TimeUnit.SECONDS)).isTrue();
        var dispatch = CompletableFuture.supplyAsync(() -> current(credential(lease)));
        // The fence waits on the source that the edit holds; a fence without the source lock waited on the request.
        awaitLockWait("%\"sharedSource\"%", "%SELECT audience_transport AS%");
        assertThat(dispatch).as("the fence waits on the edit").isNotDone();
        commit.countDown();
        edit.get(30, TimeUnit.SECONDS);

        assertThat(owner.queryForMap("SELECT version, delivery_fence FROM mentor_request WHERE id = ?", request))
                .containsEntry("version", 1)
                .containsEntry("delivery_fence", "SOURCE_EDITED");
        assertThat(current(credential(lease)))
                .as("a fence that starts after the edit")
                .isFalse();
        assertThat(dispatch.get(30, TimeUnit.SECONDS))
                .as("a fence that waited on the request while the unauthorized edit committed")
                .isFalse();
    }

    /**
     * A Slack disconnect erases the Slack store first and then the mentor rows (SlackDataEraser), and so
     * does a workspace purge (review of #5486 at 2daee75da5). Here the erasure has deleted the store row, and the fence
     * waits on that row. A fence that held the request and the attempt before it read the store deadlocked with the
     * erasure's next step, and Postgres aborted one of them. The fence now holds no mentor row while it waits.
     */
    @Test
    void shouldEraseWithoutADeadlockWhenASlackDisconnectMeetsADispatch() throws Exception {
        container = "C" + binding;
        String message = message();
        ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        seedSlackStoreRow(message);
        assertThat(current(credential(lease))).isTrue();

        var storeErased = new CountDownLatch(1);
        var go = new CountDownLatch(1);
        var erasure = CompletableFuture.runAsync(() -> {
            try (var session = administratorSession()) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(session, true));
                jdbc.execute("SET LOCAL search_path TO " + schema());
                assertThat(jdbc.update("DELETE FROM slack_message WHERE workspace_id = ?", workspace))
                        .isEqualTo(1);
                storeErased.countDown();
                awaitLatch(go);
                var _ = jdbc.queryForObject("SELECT public.mentor_erase_workspace(?)", Integer.class, workspace);
                session.commit();
            } catch (SQLException failed) {
                throw new IllegalStateException(failed);
            }
        });
        assertThat(storeErased.await(30, TimeUnit.SECONDS)).isTrue();
        var dispatch = CompletableFuture.supplyAsync(() -> current(credential(lease)));
        // Both orders wait here: before the fix, with the request and the attempt already held.
        awaitLockWait("%deleted_at IS NOT NULL FROM slack_message%");
        go.countDown();

        Throwable erasureFailure = null;
        try {
            erasure.get(60, TimeUnit.SECONDS);
        } catch (Exception failed) {
            erasureFailure = failed;
        }
        Throwable dispatchFailure = null;
        Boolean dispatched = null;
        try {
            dispatched = dispatch.get(60, TimeUnit.SECONDS);
        } catch (Exception failed) {
            dispatchFailure = failed;
        }
        assertThat(erasureFailure).as("the Slack disconnect's erasure").isNull();
        assertThat(dispatchFailure).as("the dispatch").isNull();
        assertThat(dispatched).as("the erased question").isFalse();
    }

    /**
     * Every revocation writer takes its authority guards before the provider store and the mentor rows, so the fence
     * rechecks authority first. It reads the store only after the recheck passes, and never after a revoke.
     */
    @Test
    void shouldRecheckAuthorityBeforeTheFenceReadsTheSlackStore() {
        container = "C" + binding;
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        var steps = new CopyOnWriteArrayList<String>();
        MentorAuthorization recording = mock(MentorAuthorization.class);
        when(recording.recheck(any(), any())).thenAnswer(call -> {
            steps.add("authority");
            return recheck();
        });
        MentorSourceEvidence store = (workspaceId, containerId, messageId) -> {
            steps.add("store");
            return sourceEvidence.deleted(workspaceId, containerId, messageId);
        };
        var traced = wiring(recording, store, List.of());

        assertThat(current(traced, credential(lease))).isTrue();
        assertThat(steps).containsExactly("authority", "store");

        steps.clear();
        authorized = false;
        assertThat(current(traced, credential(lease))).as("a revoke").isFalse();
        assertThat(steps).containsExactly("authority");
    }

    /**
     * B1: a Stop and an answer race on one held attempt. Exactly one settles the request: an answer that wins leaves the
     * Stop only its delivery fence, and a Stop that wins ends the holder FENCED with nothing answered. The race does not
     * choose its order; the two fixed-order tests below pin each order.
     */
    @Test
    void shouldSettleExactlyOneOfStopAndAnswerWhenTheyRace() {
        var basis = currentBasis(true);
        var answering = wiring(authorization, store(), List.of(messageRules(basis)));
        int stopped = 0;
        int answered = 0;
        for (int race = 0; race < 6; race++) {
            String message = message();
            UUID request = ask(message);
            AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
            prepare(lease);
            observe(lease);
            var barrier = new CyclicBarrier(2);

            var commit = CompletableFuture.supplyAsync(() -> {
                await(barrier);
                return commit(answering, lease, personalAnswer());
            });
            var stop = CompletableFuture.runAsync(() -> {
                await(barrier);
                admit(IngressKind.CONTROL_STOP, "s" + message, message, "1700000000.000100");
            });
            CommitResult result = commit.join();
            stop.join();

            var row = owner.queryForMap(
                    "SELECT state, end_reason, delivery_fence FROM mentor_request WHERE id = ?", request);
            if ("STOPPED".equals(row.get("state"))) {
                stopped++;
                assertThat(result)
                        .isEqualTo(
                                new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.STOPPED));
                assertThat(row).containsEntry("end_reason", "STOPPED");
                assertThat(attempt(request)).containsEntry("end_reason", "FENCED");
            } else {
                answered++;
                assertThat(row).containsEntry("state", "ANSWERED").containsEntry("delivery_fence", "STOPPED");
                assertThat(result)
                        .isEqualTo(new CommitResult.Settled(
                                MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
                assertThat(attempt(request)).containsEntry("end_reason", "ANSWERED");
            }
        }
        assertThat(stopped + answered).isEqualTo(6);
    }

    /**
     * An edit and the holder's commit race: an answer that commits first stays, and the edit of a settled question
     * changes nothing; an edit that commits first ends the holder as stale, and the next claim answers the edited text.
     */
    @Test
    void shouldSettleOnceWhenAnEditAndAnAnswerRace() {
        var answering = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        for (int race = 0; race < 6; race++) {
            String message = message();
            UUID request = ask(message);
            AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
            prepare(lease);
            observe(lease);
            var barrier = new CyclicBarrier(2);

            var commit = CompletableFuture.supplyAsync(() -> {
                await(barrier);
                return commit(answering, lease, personalAnswer());
            });
            var edit = CompletableFuture.runAsync(() -> {
                await(barrier);
                admit(IngressKind.MESSAGE_EDITED, "x" + message, message, "1700000000.000200");
            });
            CommitResult result = commit.join();
            edit.join();

            if (result.equals(
                    new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED))) {
                assertThat(owner.queryForMap(
                                "SELECT version, state, delivery_fence FROM mentor_request WHERE id = ?", request))
                        .containsEntry("version", 1)
                        .containsEntry("state", "ANSWERED")
                        .containsEntry("delivery_fence", null);
                assertThat(attempt(request)).containsEntry("end_reason", "ANSWERED");
            } else {
                assertEditWon(answering, request, lease);
            }
        }
    }

    /** The edit of the race above when it surely commits first: the holder of the old text settles nothing. */
    @Test
    void shouldAnswerOnlyTheEditedTextWhenTheEditCommitsBeforeTheAnswer() {
        var answering = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        admit(IngressKind.MESSAGE_EDITED, "x" + message, message, "1700000000.000200");

        assertThat(commit(answering, lease, personalAnswer()))
                .isInstanceOfSatisfying(
                        CommitResult.Settled.class,
                        settled -> assertThat(settled.end()).isEqualTo(MentorAttempt.EndReason.VERSION_STALE));

        assertEditWon(answering, request, lease);
    }

    private void assertEditWon(MentorAttempts answering, UUID request, AttemptLease stale) {
        assertThat(attempt(request, 1)).containsEntry("state", "ENDED").containsEntry("end_reason", "VERSION_STALE");
        assertThat(requestState(request)).isNotEqualTo("ANSWERED");
        AttemptLease edited = claimOne(WorkClass.INTERACTIVE);
        assertThat(edited.requestId()).isEqualTo(request);
        assertThat(edited.requestVersion()).isEqualTo(2);
        prepare(edited);
        observe(edited);
        assertThat(commit(answering, stale, personalAnswer()))
                .as("the stale holder commits again")
                .isInstanceOf(CommitResult.Lost.class);
        assertThat(commit(answering, edited, personalAnswer()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /** A second question is answered while the first one still runs, and the first one is answered after it. */
    @Test
    void shouldAnswerASecondQuestionWhileTheFirstStaysLeased() {
        var answering = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        UUID first = ask(message());
        AttemptLease running = claimOne(WorkClass.INTERACTIVE);
        prepare(running);
        observe(running);
        UUID second = ask(message());

        var leases = claim(WorkClass.INTERACTIVE, 2);
        assertThat(leases).singleElement().extracting(AttemptLease::requestId).isEqualTo(second);
        prepare(leases.getFirst());
        observe(leases.getFirst());
        assertThat(commit(answering, leases.getFirst(), personalAnswer()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));

        assertThat(requestState(second)).isEqualTo("ANSWERED");
        assertThat(attempt(first))
                .containsEntry("state", "LEASED")
                .containsEntry("lease_token", running.leaseToken())
                .containsEntry("end_reason", null);
        assertThat(renew(running, LEASE)).isTrue();
        assertThat(commit(answering, running, personalAnswer()))
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /** B1: the holder of an attempt whose request a Stop settled first is fenced, and its answer is not recorded. */
    @Test
    void shouldFenceTheHolderWhoseRequestWasStoppedBeforeItCommitted() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        admit(IngressKind.CONTROL_STOP, "s" + message, message, "1700000000.000100");

        var result = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease, personalAnswer());

        assertThat(result)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.FENCED, MentorRequest.State.STOPPED));
        assertThat(requestState(request)).isEqualTo("STOPPED");
    }

    /** B1: an answer committed before a Stop stays answered; the later Stop only fences the answer's delivery. */
    @Test
    void shouldKeepTheAnswerAndFenceOnlyItsDeliveryWhenAStopArrivesAfterTheCommit() {
        String message = message();
        UUID request = ask(message);
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);

        var result = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease, personalAnswer());
        admit(IngressKind.CONTROL_STOP, "s" + message, message, "1700000000.000100");

        assertThat(result)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(owner.queryForMap(
                        "SELECT state, end_reason, delivery_fence FROM mentor_request WHERE id = ?", request))
                .containsEntry("state", "ANSWERED")
                .containsEntry("end_reason", null)
                .containsEntry("delivery_fence", "STOPPED");
    }

    /** B1: the basis check gets the held attempt, its lease epoch, and the audience and stamp that intake stored. */
    @Test
    void shouldCheckTheAnswersBasisForTheHeldAttemptAndItsEpoch() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        var basis = currentBasis(true);
        var ref = new BasisRef(UUID.randomUUID());

        var result = commit(
                wiring(authorization, store(), List.of(messageRules(basis))),
                lease,
                new Outcome.Answered(ref, "Use a guard clause."));

        assertThat(result)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        verify(basis)
                .isCurrentForAttempt(
                        eq(ref),
                        eq(new Audience(Transport.SLACK, binding, container, null)),
                        eq(new ScopeStamp(
                                account, 3, 5, 7, new AuthorityScope.Slack(workspace, binding, 13, "U" + account))),
                        eq(lease.attemptId()),
                        eq(lease.leaseEpoch()));
        assertThat(requestState(request)).isEqualTo("ANSWERED");
    }

    /** B1: an answer without a basis, with a basis that is no longer current, or with no basis store, is not recorded. */
    @Test
    void shouldFailAnAnswerWhoseBasisIsMissingStaleOrUnchecked() {
        var stale = wiring(authorization, store(), List.of(messageRules(currentBasis(false))));
        var unwired = wiring(
                authorization,
                store(),
                List.of(messageRules(new StaticListableBeanFactory().getBeanProvider(MentorEvidenceBasis.class))));
        var current = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        List<Map.Entry<MentorAttempts, Outcome>> cases = List.of(
                Map.entry(current, new Outcome.Answered(null, "Use a guard clause.")),
                Map.entry(stale, personalAnswer()),
                Map.entry(unwired, personalAnswer()));
        for (var each : cases) {
            UUID request = ask(message());
            AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
            prepare(lease);
            observe(lease);

            assertThat(commit(each.getKey(), lease, each.getValue()))
                    .isEqualTo(new CommitResult.Settled(
                            MentorAttempt.EndReason.BASIS_CHANGED, MentorRequest.State.FAILED));
            assertThat(owner.queryForObject(
                            "SELECT end_reason FROM mentor_request WHERE id = ?", String.class, request))
                    .isEqualTo("BASIS_CHANGED");
        }
    }

    /** B1: a question whose asker lost the stamped authority fails its commit, whatever it read. */
    @Test
    void shouldFailAnAnswerWhoseAskerLostTheirAuthority() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        authorized = false;

        var result = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease, personalAnswer());

        assertThat(result)
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        assertThat(requestState(request)).isEqualTo("FAILED");
    }

    /** An ended personal grant is no refusal: the fence lets the attempt call on, and its default answer commits. */
    @Test
    void shouldPassTheFenceAndCommitTheAnswerWhenThePersonalGrantEnded() {
        container = "C" + binding;
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        grantEnded = true;

        assertThat(current(credential(lease))).isTrue();
        var result = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease, personalAnswer());

        assertThat(result)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
        assertThat(requestState(request)).isEqualTo("ANSWERED");
    }

    /** B1: a busy erasure fence inside the basis check rolls the whole commit back; the holder commits again later. */
    @Test
    void shouldRollTheCommitBackWhenTheBasisCheckFindsAnErasureFenceBusy() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        var busy = mock(MentorEvidenceBasis.class);
        when(busy.isCurrentForAttempt(any(), any(), any(), any(), anyLong()))
                .thenThrow(new PessimisticLockingFailureException("The conversation context fence is busy"));
        var wiring = wiring(authorization, store(), List.of(messageRules(busy)));

        assertThatThrownBy(() -> commit(wiring, lease, personalAnswer()))
                .isInstanceOf(PessimisticLockingFailureException.class);
        assertThat(attempt(request)).containsEntry("state", "LEASED").containsEntry("end_reason", null);
        assertThat(requestState(request)).isEqualTo("RUNNING");

        var retried = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease, personalAnswer());
        assertThat(retried)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /** A busy authority guard at the commit is no refusal: the commit rolls back, and the holder commits again later. */
    @Test
    void shouldRollTheCommitBackWhileTheAskersAuthorityGuardIsBusy() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        MentorAuthorization busy = mock(MentorAuthorization.class);
        when(busy.recheck(any(), any())).thenReturn(MentorAuthorization.Recheck.BUSY);
        var basis = currentBasis(true);
        var wiring = wiring(
                busy,
                store(),
                List.of(new MessageKindRules(
                        busy,
                        new StaticListableBeanFactory(Map.of("basis", basis))
                                .getBeanProvider(MentorEvidenceBasis.class),
                        new StaticListableBeanFactory(Map.of("admission", personalAdmission))
                                .getBeanProvider(PersonalModelAdmission.class),
                        commitments,
                        mock(MentorEffects.class))));

        assertThatThrownBy(() -> commit(wiring, lease, personalAnswer()))
                .isInstanceOf(CannotAcquireLockException.class);
        assertThat(attempt(request)).containsEntry("state", "LEASED").containsEntry("end_reason", null);
        assertThat(requestState(request)).isEqualTo("RUNNING");

        var retried = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease, personalAnswer());
        assertThat(retried)
                .isEqualTo(new CommitResult.Settled(MentorAttempt.EndReason.ANSWERED, MentorRequest.State.ANSWERED));
    }

    /**
     * B4: a question's prepare freezes the asker's personal route on the personal purse, with no workspace and with the
     * admitted tier, price row and limits. A reclaim rebuilds the same route from the stored columns and admits nothing.
     */
    @Test
    void shouldFreezeThePersonalRouteAtPrepareAndRebuildItOnReclaim() {
        UUID request = ask(message());
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        AttemptLease first = claimOne(WorkClass.INTERACTIVE);

        var prepared = prepare(wiring, first);

        var route = FrozenRoute.personal(personal(account));
        assertThat(prepared).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        assertThat(attempt(request))
                .containsEntry("route_payer", "PERSONAL_PURSE")
                .containsEntry("route_workspace_id", null)
                .containsEntry("route_model_id", 21L)
                .containsEntry("route_connection_id", 22L)
                .containsEntry("route_tier", "CLOUD")
                .containsEntry("route_price_id", 23L)
                .containsEntry("route_context_window_tokens", 128_000)
                .containsEntry("route_max_output_tokens", 4_096);

        lapse(first);
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        personalDecision = new PersonalAdmission.Refused(PersonalReadiness.NOT_SET_UP);
        assertThat(prepare(wiring, second)).isEqualTo(new PrepareResult.Prepared(route, List.of()));
        verify(personalAdmission, times(1)).admit(account);
    }

    /** B4: a reclaim rechecks consent for its frozen route before any call, and fails a route it no longer covers. */
    @Test
    void shouldRefuseToPrepareAReclaimWhoseFrozenRouteTheConsentNoLongerCovers() {
        UUID request = ask(message());
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        AttemptLease first = claimOne(WorkClass.INTERACTIVE);
        prepare(wiring, first);
        lapse(first);
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        resultAuthority = PersonalResultAuthority.CONSENT_CHANGED;

        assertThat(prepare(wiring, second))
                .isEqualTo(
                        new PrepareResult.Refused(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED));
        assertThat(owner.queryForObject("SELECT end_reason FROM mentor_request WHERE id = ?", String.class, request))
                .isEqualTo("CONSENT_CHANGED");
        verify(personalAdmission, times(1)).admit(account);
    }

    /** B4: a question that personal admission refuses ends before any call, with no route frozen. */
    @Test
    void shouldRefuseToPrepareAQuestionWhenPersonalAdmissionRefusesItsRoute() {
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        personalDecision = new PersonalAdmission.Refused(PersonalReadiness.CONFIRM_SCOPE);
        UUID refused = ask(message());
        assertThat(prepare(wiring, claimOne(WorkClass.INTERACTIVE)))
                .isEqualTo(new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));
        assertThat(attempt(refused)).containsEntry("route_payer", null);
        assertThat(requestEnd(refused)).isEqualTo("NOT_ADMITTED");
    }

    /** An asker who became unavailable is no setup gap: the request says so, and the attempt was still not admitted. */
    @Test
    void shouldEndAQuestionAsOwnerUnavailableWhenItsAskerBecameUnavailable() {
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        personalDecision = new PersonalAdmission.Refused(PersonalReadiness.PERSON_UNAVAILABLE);
        UUID refused = ask(message());

        assertThat(prepare(wiring, claimOne(WorkClass.INTERACTIVE)))
                .isEqualTo(new PrepareResult.Refused(MentorAttempt.EndReason.NOT_ADMITTED, MentorRequest.State.FAILED));

        assertThat(attempt(refused)).containsEntry("route_payer", null).containsEntry("end_reason", "NOT_ADMITTED");
        assertThat(requestEnd(refused)).isEqualTo("OWNER_UNAVAILABLE");
    }

    /**
     * The write fence lets nobody claim, prepare or commit the question of an asker who became unavailable, so the
     * control pass ends it, and the request names the asker and not the time that ran out.
     */
    @ParameterizedTest
    @CsvSource({
        "ACTIVE, EXPIRED, DEADLINE_PASSED",
        "BLOCKED, FAILED, OWNER_UNAVAILABLE",
        "DELETING, FAILED, OWNER_UNAVAILABLE"
    })
    void shouldSayThatTheAskerIsUnavailableWhenTheirQuestionRunsOutOfTime(String status, String state, String reason) {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        owner.update("UPDATE account SET status = ? WHERE id = ?", status, account);
        if (!status.equals("ACTIVE")) assertThat(prepare(attempts, lease)).isEqualTo(new PrepareResult.Lost());
        owner.update("UPDATE mentor_request SET deadline = now() - interval '1 second' WHERE id = ?", request);

        Integer ended = new TransactionTemplate(transactions)
                .execute(tx -> attempts.control(account, MentorRequest.Kind.MESSAGE, 10));

        assertThat(ended).isOne();
        assertThat(requestState(request)).isEqualTo(state);
        assertThat(requestEnd(request)).isEqualTo(reason);
        assertThat(attempt(request)).containsEntry("state", "ENDED").containsEntry("end_reason", "REQUEST_EXPIRED");
    }

    /** The sources under an answer come from these edges, so a reclaim must not leave what only the first claim read. */
    @Test
    void shouldNameOnlyWhatTheCurrentClaimReadWhenAReclaimPreparesAgain() {
        var read = new AtomicReference<>(List.of("first", "both"));
        PersonalCommitments reader = (accountId, attemptId) -> {
            if (!read.get().isEmpty())
                basisWrites.record(
                        accountId,
                        attemptId,
                        read.get().stream()
                                .map(id -> new BasisEdgeRef(BasisKind.ADVICE, id, "r1", Instant.EPOCH))
                                .toList());
            return List.of();
        };
        commitments = new PersonalTurnCommitments(
                new StaticListableBeanFactory(Map.of("reader", reader)).getBeanProvider(PersonalCommitments.class),
                basisRecorder);
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        UUID request = ask(message());
        AttemptLease first = claimOne(WorkClass.INTERACTIVE);
        prepare(wiring, first);
        assertThat(readBy(first)).containsExactly("first", "both");

        lapse(first);
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        read.set(List.of("both", "second"));
        prepare(wiring, second);
        assertThat(second.attemptId()).isEqualTo(first.attemptId());
        assertThat(readBy(second)).containsExactly("both", "second");

        lapse(second);
        AttemptLease third = claimOne(WorkClass.INTERACTIVE);
        read.set(List.of());
        prepare(wiring, third);
        assertThat(readBy(third)).isEmpty();
        assertThat(attempt(request)).containsEntry("state", "LEASED").containsEntry("claims", 3);
    }

    /** #6019: two records of one attempt at the same time number their edges one after the other. */
    @Test
    void shouldNumberTheEdgesApartWhenTwoRecordsOfOneAttemptOverlap() throws Exception {
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        recordRead(lease, "before");
        var first =
                HeldTransaction.holdIn(new TransactionTemplate(transactions), jdbc, () -> recordRead(lease, "first"));

        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> recordRead(lease, "second"));
        first.commitAfter(
                second,
                () -> assertThat(second)
                        .as("the second record waits for the first")
                        .isNotDone());

        second.get(30, TimeUnit.SECONDS);
        assertThat(owner.queryForList(
                        "SELECT ordinal || ' ' || ref_id FROM mentor_attempt_basis_edge WHERE attempt_id = ?"
                                + " ORDER BY ordinal",
                        String.class,
                        lease.attemptId()))
                .containsExactly("0 before", "1 first", "2 second");
    }

    /** Records one read of the attempt, in the caller's transaction or its own. */
    private void recordRead(AttemptLease lease, String reference) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(account);
            basisWrites.record(
                    account,
                    lease.attemptId(),
                    List.of(new BasisEdgeRef(BasisKind.ADVICE, reference, "r1", Instant.EPOCH)));
        });
    }

    /** #6019: the record shares the attempt until its transaction ends, so nothing renews or ends it meanwhile. */
    @ParameterizedTest
    @ValueSource(strings = {"renew", "commit"})
    void shouldLetARenewAndACommitWaitWhileARecordHoldsTheAttempt(String writer) throws Exception {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        var recording =
                HeldTransaction.holdIn(new TransactionTemplate(transactions), jdbc, () -> recordRead(lease, "a1"));

        CompletableFuture<Object> waiting = CompletableFuture.supplyAsync(() -> writer.equals("renew")
                ? renew(lease, LEASE)
                : commit(wiring, lease, new Outcome.Failed(Refusal.CAPACITY)));
        recording.commitAfter(
                waiting,
                () -> assertThat(waiting)
                        .as("the %s waits for the record", writer)
                        .isNotDone());

        assertThat(waiting.get(30, TimeUnit.SECONDS))
                .isEqualTo(
                        writer.equals("renew")
                                ? true
                                : new CommitResult.Settled(
                                        MentorAttempt.EndReason.TEMPORARY, MentorRequest.State.FAILED));
        assertThat(readBy(lease)).containsExactly("a1");
        assertThat(requestState(request)).isEqualTo(writer.equals("renew") ? "RUNNING" : "FAILED");
    }

    private @Nullable String requestEnd(UUID request) {
        return owner.queryForObject("SELECT end_reason FROM mentor_request WHERE id = ?", String.class, request);
    }

    /** What the attempt's basis names, in recorded order. */
    private List<@Nullable String> readBy(AttemptLease lease) {
        return owner.queryForList(
                "SELECT ref_id FROM mentor_attempt_basis_edge WHERE attempt_id = ? ORDER BY ordinal",
                String.class,
                lease.attemptId());
    }

    /** B4: the schema refuses a personal route that misses any of its admitted terms. */
    @ParameterizedTest
    @ValueSource(strings = {"route_tier", "route_price_id", "route_context_window_tokens", "route_max_output_tokens"})
    void shouldRefuseAPersonalRouteWithoutOneOfItsTerms(String missing) {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease);

        assertThatThrownBy(() -> owner.update(
                        "UPDATE mentor_attempt SET " + missing + " = NULL WHERE id = ?", lease.attemptId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_attempt_route_personal");
        assertThat(attempt(request)).containsEntry("route_payer", "PERSONAL_PURSE");
    }

    /** B4: the schema refuses a personal route on the undeclared tier, which admission never admits. */
    @Test
    void shouldRefuseAPersonalRouteOnTheUndeclaredTier() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(wiring(authorization, store(), List.of(messageRules(currentBasis(true)))), lease);

        assertThatThrownBy(() -> owner.update(
                        "UPDATE mentor_attempt SET route_tier = 'UNDECLARED' WHERE id = ?", lease.attemptId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_attempt_route_personal");
        assertThat(attempt(request)).containsEntry("route_tier", "CLOUD");
    }

    /** B4: an answer on the personal purse commits only while the person's consent still covers its route. */
    @Test
    void shouldFailAPersonalAnswerWhoseResultTheConsentNoLongerCovers() {
        UUID request = ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        var wiring = wiring(authorization, store(), List.of(messageRules(currentBasis(true))));
        prepare(wiring, lease);
        observe(lease);
        resultAuthority = PersonalResultAuthority.CONSENT_CHANGED;

        assertThat(commit(wiring, lease, personalAnswer()))
                .isEqualTo(
                        new CommitResult.Settled(MentorAttempt.EndReason.CONSENT_CHANGED, MentorRequest.State.FAILED));
        assertThat(owner.queryForObject("SELECT end_reason FROM mentor_request WHERE id = ?", String.class, request))
                .isEqualTo("CONSENT_CHANGED");
        verify(personalAdmission).authorizeResult(personal(account));
    }

    private static PersonalRoute personal(long account) {
        return new PersonalRoute(account, 21, 22, DataHandlingTier.CLOUD, 23, 128_000, 4_096);
    }

    /** A prepare in its own transaction, as the runner's prepare makes it. */
    private PrepareResult prepare(MentorAttempts wiring, AttemptLease lease) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> wiring.prepare(lease)));
    }

    private MessageKindRules messageRules(MentorEvidenceBasis basis) {
        return messageRules(
                new StaticListableBeanFactory(Map.of("basis", basis)).getBeanProvider(MentorEvidenceBasis.class));
    }

    private MessageKindRules messageRules(ObjectProvider<MentorEvidenceBasis> bases) {
        return new MessageKindRules(
                authorization,
                bases,
                new StaticListableBeanFactory(Map.of("admission", personalAdmission))
                        .getBeanProvider(PersonalModelAdmission.class),
                commitments,
                mock(MentorEffects.class));
    }

    private static MentorEvidenceBasis currentBasis(boolean current) {
        var basis = mock(MentorEvidenceBasis.class);
        when(basis.isCurrentForAttempt(any(), any(), any(), any(), anyLong())).thenReturn(current);
        return basis;
    }

    private static Outcome.Answered personalAnswer() {
        return new Outcome.Answered(new BasisRef(UUID.randomUUID()), "Use a guard clause.");
    }

    /** A commit in its own transaction, as the runner's commit makes it. */
    private CommitResult commit(MentorAttempts wiring, AttemptLease lease, Outcome outcome) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> wiring.commit(lease, outcome)));
    }

    private IngressEnvelope envelope(IngressKind kind, String event, String message, String revision) {
        Instant now = Instant.now();
        return new IngressEnvelope(
                kind,
                new ProviderEventKey(binding, event),
                new VerifiedActor("U" + account, account),
                new Binding(workspace, binding, "T" + binding),
                new Audience(Transport.SLACK, binding, container, null),
                new MessageRef(message, revision),
                "provider-event:1",
                now,
                now);
    }

    private void seedSlackStoreRow(String message) throws SQLException {
        try (var session = administratorSession()) {
            var seed = new JdbcTemplate(new SingleConnectionDataSource(session, true));
            seed.execute("SET LOCAL session_replication_role = replica");
            seed.execute("SET LOCAL search_path TO " + schema());
            assertThat(seed.update("""
                            INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts, text,
                                ingested_at)
                            VALUES (?, ?, ?, ?, 'question', clock_timestamp())
                            """, workspace, "T" + binding, container, message))
                    .isEqualTo(1);
            session.commit();
        }
    }

    private Connection administratorSession() throws SQLException {
        var administrator = PostgreSQLTestContainer.administrator();
        var session = DriverManager.getConnection(
                administrator.jdbcUrl(), administrator.username(), administrator.password());
        session.setAutoCommit(false);
        return session;
    }

    private String schema() {
        return Objects.requireNonNull(owner.queryForObject("SELECT current_schema()", String.class));
    }

    /**
     * Waits until a session waits on a lock in a statement that matches one of the patterns. The view keeps only the
     * first 1024 bytes of a statement, so a pattern matches its start.
     */
    private void awaitLockWait(String... patterns) throws SQLException {
        try (var session = administratorSession()) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(session, true));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(30))
                    .pollInterval(Duration.ofMillis(50))
                    .untilAsserted(() -> {
                        Long waiting = jdbc.queryForObject(
                                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                                        + " AND query LIKE ANY (?)",
                                Long.class,
                                (Object) patterns);
                        session.rollback();
                        assertThat(waiting)
                                .as("sessions that wait on a lock in a statement like %s", String.join(", ", patterns))
                                .isPositive();
                    });
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private UUID ask(String message) {
        var admission = admit(IngressKind.MESSAGE, "e" + message, message, "1700000000.000100");
        return Objects.requireNonNull(((Admission.Admitted) admission).request())
                .requestId();
    }

    private Admission admit(IngressKind kind, String event, String message, String revision) {
        return inTransaction(() -> intake.admit(envelope(kind, event, message, revision), Producer.MENTOR));
    }

    /** A claim in its own transaction, as each scheduler pass makes it. */
    private List<AttemptLease> claim(WorkClass workClass, int limit) {
        return Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> attempts.claim(account, workClass, limit, LEASE)));
    }

    private AttemptLease claimOne(WorkClass workClass) {
        var leases = claim(workClass, 1);
        assertThat(leases).hasSize(1);
        return leases.getFirst();
    }

    /** What prepare (R2a4) freezes: the payer, model and connection of the route. */
    private void prepare(AttemptLease lease) {
        owner.update("""
                UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_model_catalog = 'WORKSPACE', route_workspace_id = ?, route_model_id = ?,
                    route_connection_id = ? WHERE id = ?
                """, workspace, MODEL, CONNECTION, lease.attemptId());
    }

    /** What bind (R2a4) stores: an observation taken for this lease epoch, now. */
    private void observe(AttemptLease lease) {
        owner.update("""
                UPDATE mentor_attempt SET observed_epoch = ?, observed_at = clock_timestamp(), observed_reader_epoch = 5,
                    observed_readers = ARRAY['U' || account_id] WHERE id = ?
                """, lease.leaseEpoch(), lease.attemptId());
    }

    /** What the Slack store writes for a delete that its own ingest admitted. */
    private void tombstoneInSlackStore(String message) throws SQLException {
        var administrator = PostgreSQLTestContainer.administrator();
        try (var session = DriverManager.getConnection(
                administrator.jdbcUrl(), administrator.username(), administrator.password())) {
            session.setAutoCommit(false);
            var seed = new JdbcTemplate(new SingleConnectionDataSource(session, true));
            seed.execute("SET LOCAL session_replication_role = replica");
            seed.execute("SET LOCAL search_path TO " + owner.queryForObject("SELECT current_schema()", String.class));
            assertThat(seed.update("""
                            INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts, text,
                                deleted_at, ingested_at)
                            VALUES (?, ?, ?, ?, NULL, clock_timestamp(), clock_timestamp())
                            """, workspace, "T" + binding, container, message))
                    .isEqualTo(1);
            session.commit();
        }
    }

    private void lapse(AttemptLease lease) {
        owner.update(
                "UPDATE mentor_attempt SET leased_until = clock_timestamp() - interval '1 second' WHERE id = ?",
                lease.attemptId());
    }

    private AttemptCredential credential(AttemptLease lease) {
        return new AttemptCredential(
                lease.accountId(),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leaseToken(),
                ModelCatalog.WORKSPACE,
                MODEL,
                CONNECTION,
                PayerKind.WORKSPACE,
                workspace);
    }

    private PersonalAttemptCredential personal(AttemptLease lease) {
        return personal(lease.accountId(), lease, lease.leaseToken());
    }

    private PersonalAttemptCredential personal(long account, AttemptLease lease, UUID token) {
        return new PersonalAttemptCredential(account, lease.attemptId(), lease.leaseEpoch(), token, route(account));
    }

    private PersonalAttemptCredential personal(AttemptLease lease, PersonalRoute route) {
        return new PersonalAttemptCredential(
                lease.accountId(), lease.attemptId(), lease.leaseEpoch(), lease.leaseToken(), route);
    }

    /** The personal route that {@link #freezePersonal} freezes, for {@code account}. */
    private static PersonalRoute route(long account) {
        return new PersonalRoute(account, MODEL, CONNECTION, CLOUD, 1, 128_000, 4_096);
    }

    /** {@code frozen} with one changed term: the owner, model, connection, tier, price row or output limit. */
    private static PersonalRoute with(
            PersonalRoute frozen,
            long account,
            long model,
            long connection,
            DataHandlingTier tier,
            long price,
            int output) {
        return new PersonalRoute(account, model, connection, tier, price, frozen.contextWindowTokens(), output);
    }

    /** What personal admission freezes on a held attempt: the purse pays, on {@link #route}'s terms. */
    private void freezePersonal(AttemptLease lease) {
        owner.update("""
                UPDATE mentor_attempt SET route_payer = 'PERSONAL_PURSE', route_model_catalog = 'INSTANCE', route_workspace_id = NULL, route_model_id = ?,
                    route_connection_id = ?, route_tier = 'CLOUD', route_price_id = 1,
                    route_context_window_tokens = 128000, route_max_output_tokens = 4096
                WHERE id = ?
                """, MODEL, CONNECTION, lease.attemptId());
    }

    /**
     * The instance as personal AI needs it, for this test's account: a cloud model in the cloud slot, both caps, and the
     * account's confirmed cloud choice. Earlier tests can leave personal calls of an unknown cost, which would stop
     * every grant of this month, so the purse starts empty.
     *
     * @return the route that admission freezes now
     */
    private PersonalRoute personalPurseReady() {
        owner.update("DELETE FROM llm_usage_event WHERE source_type = 'PERSONAL_CONVERSATION'");
        owner.update(
                "INSERT INTO instance_llm_settings(id,allow_workspace_connections) VALUES (1,true) ON CONFLICT (id) DO NOTHING");
        owner.update("""
                INSERT INTO llm_budget(id,purse,monthly_usd,account_limit_usd,version) VALUES (gen_random_uuid(),'PERSONAL',100,50,0)
                ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE SET monthly_usd=100, account_limit_usd=50,
                    confirmed_usd=0, upper_bound_usd=0, open_usd=0, unmeasured_calls=0, unknown_calls=0
                """);
        owner.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                account);
        assignCloud(personalModel());
        return admitted();
    }

    private PersonalRoute admitted() {
        var admission = new TransactionTemplate(transactions).execute(status -> serverAdmission.admit(account));
        return ((PersonalAdmission.Admitted) Objects.requireNonNull(admission)).route();
    }

    /** A priced cloud model with known limits on its own connection. */
    private LlmModel personalModel() {
        var connection = connections.save(LlmCatalogTestFixtures.connection("mentor-personal-" + System.nanoTime()));
        LlmModel model = LlmCatalogTestFixtures.model(connection, "mentor-personal-" + System.nanoTime(), "mentor");
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setPer1mCacheReadUsd(BigDecimal.ONE);
        price.setPer1mCacheWriteUsd(BigDecimal.ONE);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        return model;
    }

    private void assignCloud(LlmModel model) {
        owner.update(
                "INSERT INTO personal_model_assignment (tier, llm_model_id, changed_at) VALUES ('CLOUD', ?, now())"
                        + " ON CONFLICT (tier) DO UPDATE SET llm_model_id = EXCLUDED.llm_model_id,"
                        + " changed_at = EXCLUDED.changed_at",
                model.getId());
    }

    /** What personal admission freezes on the held attempt: the purse pays, on {@code route}'s terms. */
    private void freezeOn(AttemptLease lease, PersonalRoute route) {
        owner.update(
                """
                UPDATE mentor_attempt SET route_payer = 'PERSONAL_PURSE', route_model_catalog = 'INSTANCE', route_workspace_id = NULL, route_model_id = ?,
                    route_connection_id = ?, route_tier = ?, route_price_id = ?, route_context_window_tokens = ?,
                    route_max_output_tokens = ?
                WHERE id = ?
                """,
                route.modelId(),
                route.connectionId(),
                route.tier().name(),
                route.priceId(),
                route.contextWindowTokens(),
                route.maxOutputTokens(),
                lease.attemptId());
    }

    /** A request whose leased attempt froze the purse's {@code route}. */
    private AttemptLease personalAttempt(UUID request, PersonalRoute route) {
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        assertThat(lease.requestId()).isEqualTo(request);
        freezeOn(lease, route);
        return lease;
    }

    /** The question on the real model gateway, with the server's lease check. */
    private ReviewModelCalls.Answer askTheModel(PersonalAttemptCredential credential) {
        return askTheModel(new StaticListableBeanFactory(Map.of("leases", personalLeases)), credential);
    }

    /** The question on the real model gateway, with the lease check that {@code leases} hold, if any. */
    private ReviewModelCalls.Answer askTheModel(
            StaticListableBeanFactory leases, PersonalAttemptCredential credential) {
        ExchangeFilterFunction provider = (request, next) -> {
            providerCalls.incrementAndGet();
            HttpStatus status = providerAnswer;
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    // The short wait of a provider that refuses the call.
                    .header("retry-after-ms", "1")
                    .body(status.is2xxSuccessful() ? PROVIDER_ANSWER : "{\"error\":{\"message\":\"slow down\"}}")
                    .build());
        };
        return MentorModelProxy.personal(
                        context, leases.getBeanProvider(PersonalAttemptLeases.class), () -> poolHasRoom, pool, provider)
                .ask(credential, Instant.now().plus(LEASE), QUESTION, false);
    }

    /** The call was refused with {@code answer} before any byte left, and the purse holds nothing for it. */
    private void assertNotSent(AttemptLease lease, ReviewModelCalls.Answer answer, ReviewModelCalls.Answer expected) {
        assertThat(answer).isEqualTo(expected);
        assertThat(providerCalls).hasValue(0);
        assertThat(personalCalls(lease)).isZero();
    }

    /** The attempt's call under {@code epoch}. */
    private Map<String, @Nullable Object> personalCall(AttemptLease lease, long epoch) {
        return owner.queryForMap(
                "SELECT id, call_state, source_type, funding_source, payer_account_id, workspace_id, input_tokens,"
                        + " output_tokens, cost_usd FROM llm_usage_event WHERE source_id = ? AND lease_epoch = ?",
                lease.attemptId(),
                epoch);
    }

    /** A person's question as the Mentor asks it: one tool for the answer. */
    private record Question(String system, String input, String toolName, String toolDescription, String toolParameters)
            implements ReviewModelCalls.Prompt {
        /** A person's question is no session of a review, and the personal call never reads one. */
        @Override
        public ReviewModelCalls.Session session() {
            throw new UnsupportedOperationException("A person's question has no review session");
        }
    }

    private long personalCalls(AttemptLease lease) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM llm_usage_event WHERE source_id = ?", Long.class, lease.attemptId()));
    }

    /** The lease check in its own transaction, as the proxy's grant runs it. */
    private boolean isCurrent(PersonalAttemptCredential credential) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> personalLeases.isCurrent(credential)));
    }

    private boolean renew(AttemptLease lease, Duration duration) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> attempts.renew(lease, duration)));
    }

    /**
     * A busy authority guard is no refusal: the fence fails the caller's transaction, and the same credential passes
     * once the guard is free.
     */
    @Test
    void shouldFailTheFenceWithoutRefusingWhileAnAuthorityGuardIsBusy() {
        container = "C" + binding;
        ask(message());
        AttemptLease lease = claimOne(WorkClass.INTERACTIVE);
        prepare(lease);
        observe(lease);
        MentorAuthorization busy = mock(MentorAuthorization.class);
        when(busy.recheck(any(), any())).thenReturn(MentorAuthorization.Recheck.BUSY);
        var wiring = wiring(busy, store(), List.of());

        assertThatThrownBy(() -> current(wiring, credential(lease))).isInstanceOf(CannotAcquireLockException.class);
        assertThat(current(credential(lease))).isTrue();
    }

    private MentorAuthorization.Recheck recheck() {
        if (!authorized) return MentorAuthorization.Recheck.STALE;
        return grantEnded ? MentorAuthorization.Recheck.GRANT_ENDED : MentorAuthorization.Recheck.CURRENT;
    }

    private boolean current(AttemptCredential credential) {
        return current(attempts, credential);
    }

    /** The dispatch fence of one wiring, in its own transaction as a grant runs it. */
    private boolean current(MentorAttempts wiring, AttemptCredential credential) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> wiring.current(credential)));
    }

    private Map<String, @Nullable Object> attempt(UUID request) {
        return owner.queryForMap("SELECT * FROM mentor_attempt WHERE request_id = ?", request);
    }

    private Map<String, @Nullable Object> attempt(UUID request, int version) {
        return owner.queryForMap(
                "SELECT * FROM mentor_attempt WHERE request_id = ? AND request_version = ?", request, version);
    }

    private @Nullable String requestState(UUID request) {
        return owner.queryForObject("SELECT state FROM mentor_request WHERE id = ?", String.class, request);
    }

    private Admission inTransaction(Supplier<Admission> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> work.get()));
    }

    private static String message() {
        var random = ThreadLocalRandom.current();
        return random.nextLong(1_000_000_000L, 9_999_999_999L) + "." + random.nextInt(100_000, 999_999);
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    /** The write fence admits an account with a linked identity only. */
    private long linkedAccount() {
        Account saved = accounts.saveAndFlush(new Account("Mentor asker"));
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(saved);
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey("mentor-asker-" + saved.getId());
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(saved.getId());
    }
}
