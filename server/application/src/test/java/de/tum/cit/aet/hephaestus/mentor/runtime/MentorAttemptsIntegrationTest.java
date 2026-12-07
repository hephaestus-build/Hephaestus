package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.agent.proxy.SandboxModelProxy;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.mentor.runtime.AttemptCredential.PayerKind;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptGrants;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCallOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalGrant;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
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
import java.util.function.Function;
import java.util.function.Supplier;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
    private MentorAttemptRepository attemptRows;

    /** The Slack adapter that the server wires for the mentor's store evidence. */
    @Autowired
    private MentorSourceEvidence sourceEvidence;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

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

    /** A chat request as the runner sends it: no stream, an output limit under the route's. */
    private static final byte[] CHAT = """
            {"model":"mentor","messages":[{"role":"user","content":"What should I check first?"}],"max_tokens":64}
            """.getBytes(StandardCharsets.UTF_8);

    private static final String ANSWER = """
            {"id":"c1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},
            "finish_reason":"stop"}],"usage":{"prompt_tokens":12,"completion_tokens":3,"total_tokens":15}}
            """;

    /** The model calls that reached the provider. */
    private final AtomicInteger providerCalls = new AtomicInteger();

    private volatile HttpStatus providerAnswer = HttpStatus.OK;
    private volatile PersonalAttemptGrants.GrantCheck grantCheck = PersonalAttemptGrants.GrantCheck.HELD;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final long binding = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    private final long workspace = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    /** Where the asker asks: a DM unless a test asks in a channel, the only place that the Slack store keeps. */
    private String container = "D" + binding;

    private MentorAuthorization authorization;

    @Autowired
    private PersonalTurnCommitments commitments;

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
    /** Whether intake's capture admits the asker; false refuses an edit. */
    private volatile boolean capturing = true;

    @BeforeEach
    void setUp() {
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
        intake = new MentorIntake(rows, fence, owners, authorization, mock(MentorEffects.class));
        attempts = wiring(authorization, store(), List.of());
    }

    /** The runtime with this test's ports and request kind rules, on the server's own repositories and fences. */
    private MentorAttempts wiring(
            MentorAuthorization authority, MentorSourceEvidence evidence, List<MentorRequestKindRules> kinds) {
        return new MentorAttempts(attemptRows, copies, fence, owners, authority, evidence, kinds);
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
                        linkedAccount(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch() + 1,
                        c.leaseToken(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        UUID.randomUUID(),
                        MODEL,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        MODEL + 1,
                        CONNECTION,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        MODEL,
                        CONNECTION + 1,
                        c.payer(),
                        c.payerWorkspaceId()),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
                        MODEL,
                        CONNECTION,
                        PayerKind.PERSONAL_PURSE,
                        null),
                c -> new AttemptCredential(
                        c.accountId(),
                        c.attemptId(),
                        c.leaseEpoch(),
                        c.leaseToken(),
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
                "UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = ? WHERE id = ?",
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
                "UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = ? WHERE id = ?",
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

    /** Case 1: a held lease and grant send the call once, and the ledger measures it on the person's purse. */
    @Test
    void shouldSendAPersonalCallOnceAndMeasureItWhenTheLeaseAndGrantHold() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);

        var outcome = modelCalls().send(personal(lease, route), CHAT);

        assertThat(outcome)
                .asInstanceOf(InstanceOfAssertFactories.type(PersonalCallOutcome.Answered.class))
                .extracting(answered -> new String(answered.body(), StandardCharsets.UTF_8))
                .asString()
                .contains("\"content\":\"ok\"");
        assertThat(providerCalls).hasValue(1);
        assertThat(personalCall(lease))
                .containsEntry("call_state", "ENDED")
                .containsEntry("payer_account_id", account)
                .containsEntry("input_tokens", 12L)
                .containsEntry("output_tokens", 3L);
    }

    /** Case 2: a Stop ends the lease, so the next call is refused before any byte leaves and holds nothing. */
    @Test
    void shouldRefuseAPersonalCallWithoutSendingItWhenTheOwnerStopsTheRequest() {
        PersonalRoute route = personalPurseReady();
        String message = message();
        AttemptLease lease = personalAttempt(ask(message), route);
        admit(IngressKind.CONTROL_STOP, "e8", message, "1700000000.000100");

        assertNotSent(lease, modelCalls().send(personal(lease, route), CHAT), PersonalCallOutcome.Cause.STALE_ATTEMPT);
    }

    /** Case 3: after a reclaim, the old holder's call is refused; the new holder's credential is another one. */
    @Test
    void shouldRefuseTheOldHoldersPersonalCallWhenAReclaimTookTheLease() {
        PersonalRoute route = personalPurseReady();
        AttemptLease first = personalAttempt(ask(message()), route);
        lapse(first);
        AttemptLease second = claimOne(WorkClass.INTERACTIVE);
        assertThat(second.attemptId()).isEqualTo(first.attemptId());

        assertNotSent(first, modelCalls().send(personal(first, route), CHAT), PersonalCallOutcome.Cause.STALE_ATTEMPT);
    }

    /** Case 4: a lapsed lease sends no call. */
    @Test
    void shouldRefuseAPersonalCallWithoutSendingItWhenTheLeaseLapsed() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        lapse(lease);

        assertNotSent(lease, modelCalls().send(personal(lease, route), CHAT), PersonalCallOutcome.Cause.STALE_ATTEMPT);
    }

    /** Case 5: a settled request sends no call. */
    @Test
    void shouldRefuseAPersonalCallWithoutSendingItWhenTheRequestSettled() {
        PersonalRoute route = personalPurseReady();
        UUID request = ask(message());
        AttemptLease lease = personalAttempt(request, route);
        owner.update("UPDATE mentor_request SET state = 'ANSWERED' WHERE id = ?", request);

        assertNotSent(lease, modelCalls().send(personal(lease, route), CHAT), PersonalCallOutcome.Cause.STALE_ATTEMPT);
    }

    /**
     * Cases 6 and 6a: an ended grant refuses the call, and a busy grant refuses it so the runner asks again. Both stop
     * before the dispatch grant, so the purse holds nothing.
     */
    @ParameterizedTest
    @EnumSource(
            value = PersonalAttemptGrants.GrantCheck.class,
            names = {"ENDED", "BUSY"})
    void shouldRefuseAPersonalCallBeforeItsDispatchGrantWhenTheGrantCheckRefuses(
            PersonalAttemptGrants.GrantCheck refused) {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        grantCheck = refused;

        assertNotSent(
                lease,
                modelCalls().send(personal(lease, route), CHAT),
                refused == PersonalAttemptGrants.GrantCheck.ENDED
                        ? PersonalCallOutcome.Cause.GRANT_ENDED
                        : PersonalCallOutcome.Cause.GRANT_BUSY);
    }

    /**
     * Case 6b: once an earlier call holds the account's whole share, the dispatch grant refuses the next call, and it is
     * not sent.
     */
    @Test
    void shouldRefuseAPersonalCallWithoutSendingItWhenTheDispatchGrantRefusesIt() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        owner.update("UPDATE instance_llm_settings SET personal_account_monthly_budget_usd = 0.01 WHERE id = 1");
        try {
            assertThat(serverAdmission.grant(personal(lease, route), new BigDecimal("0.01"), null))
                    .isInstanceOf(PersonalGrant.Granted.class);

            assertThat(modelCalls().send(personal(lease, route), CHAT))
                    .isEqualTo(new PersonalCallOutcome.Refused(PersonalCallOutcome.Cause.NOT_GRANTED));
            assertThat(providerCalls).hasValue(0);
            assertThat(personalCalls(lease)).as("only the earlier hold").isEqualTo(1);
        } finally {
            owner.update("UPDATE instance_llm_settings SET personal_account_monthly_budget_usd = 50 WHERE id = 1");
        }
    }

    /** Cases 7 and 7a: without the lease check or the grant check, this runtime sends no personal call. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseEveryPersonalCallWhenACheckIsAbsent(boolean withLeaseCheck) {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        var calls = withLeaseCheck
                ? modelCalls(personalLeases, null)
                : modelCalls(null, credential -> PersonalAttemptGrants.GrantCheck.HELD);

        assertNotSent(lease, calls.send(personal(lease, route), CHAT), PersonalCallOutcome.Cause.UNAVAILABLE);
    }

    /**
     * Case 8: a provider that asks for a short wait gets the call once. The proxy absorbs such an answer for other calls;
     * a personal call is answered as failed, and its row ends with no cost. Asking again is the runner's decision.
     */
    @Test
    void shouldSendAThrottledPersonalCallOnlyOnce() {
        PersonalRoute route = personalPurseReady();
        AttemptLease lease = personalAttempt(ask(message()), route);
        providerAnswer = HttpStatus.TOO_MANY_REQUESTS;

        var outcome = modelCalls().send(personal(lease, route), CHAT);

        assertThat(outcome).isEqualTo(new PersonalCallOutcome.Refused(PersonalCallOutcome.Cause.FAILED));
        assertThat(providerCalls).hasValue(1);
        assertThat(personalCall(lease)).containsEntry("call_state", "ENDED").containsEntry("output_tokens", 0L);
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
     * A Slack disconnect erases the Slack store first and then the mentor rows (SlackWorkspaceContentEraser), and so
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
                return commit(answering, lease, new Outcome.Answered(new BasisRef(UUID.randomUUID())));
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
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))),
                lease,
                new Outcome.Answered(new BasisRef(UUID.randomUUID())));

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
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))),
                lease,
                new Outcome.Answered(new BasisRef(UUID.randomUUID())));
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

        var result =
                commit(wiring(authorization, store(), List.of(messageRules(basis))), lease, new Outcome.Answered(ref));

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
                Map.entry(current, new Outcome.Answered(null)),
                Map.entry(stale, new Outcome.Answered(new BasisRef(UUID.randomUUID()))),
                Map.entry(unwired, new Outcome.Answered(new BasisRef(UUID.randomUUID()))));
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
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))),
                lease,
                new Outcome.Answered(new BasisRef(UUID.randomUUID())));

        assertThat(result)
                .isEqualTo(new CommitResult.Settled(
                        MentorAttempt.EndReason.AUTHORIZATION_CHANGED, MentorRequest.State.FAILED));
        assertThat(requestState(request)).isEqualTo("FAILED");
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

        assertThatThrownBy(() -> commit(wiring, lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
                .isInstanceOf(PessimisticLockingFailureException.class);
        assertThat(attempt(request)).containsEntry("state", "LEASED").containsEntry("end_reason", null);
        assertThat(requestState(request)).isEqualTo("RUNNING");

        var retried = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))),
                lease,
                new Outcome.Answered(new BasisRef(UUID.randomUUID())));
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

        assertThatThrownBy(() -> commit(wiring, lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
                .isInstanceOf(CannotAcquireLockException.class);
        assertThat(attempt(request)).containsEntry("state", "LEASED").containsEntry("end_reason", null);
        assertThat(requestState(request)).isEqualTo("RUNNING");

        var retried = commit(
                wiring(authorization, store(), List.of(messageRules(currentBasis(true)))),
                lease,
                new Outcome.Answered(new BasisRef(UUID.randomUUID())));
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

        assertThat(commit(wiring, lease, new Outcome.Answered(new BasisRef(UUID.randomUUID()))))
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
                UPDATE mentor_attempt SET route_payer = 'WORKSPACE', route_workspace_id = ?, route_model_id = ?,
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

    /**
     * What the Slack store writes for a delete that its own ingest admitted. The superuser seeds it with foreign keys
     * off, so the test needs no workspace row.
     */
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
                UPDATE mentor_attempt SET route_payer = 'PERSONAL_PURSE', route_workspace_id = NULL, route_model_id = ?,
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
        owner.update("INSERT INTO instance_llm_settings (id, allow_workspace_connections, personal_monthly_budget_usd,"
                + " personal_account_monthly_budget_usd) VALUES (1, true, 100, 50) ON CONFLICT (id) DO UPDATE SET"
                + " personal_monthly_budget_usd = 100, personal_account_monthly_budget_usd = 50");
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
                UPDATE mentor_attempt SET route_payer = 'PERSONAL_PURSE', route_workspace_id = NULL, route_model_id = ?,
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

    /** The personal model call port with the server's lease check and this test's grant answer. */
    private PersonalModelCalls modelCalls() {
        return modelCalls(personalLeases, credential -> grantCheck);
    }

    /** The port on the real proxy and dispatch grant, with these checks and a provider that counts what reaches it. */
    private PersonalModelCalls modelCalls(
            @Nullable PersonalAttemptLeases leases, @Nullable PersonalAttemptGrants grants) {
        ExchangeFilterFunction provider = (request, next) -> {
            providerCalls.incrementAndGet();
            return Mono.just(ClientResponse.create(providerAnswer)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(providerAnswer.is2xxSuccessful() ? ANSWER : "{\"error\":{\"message\":\"slow down\"}}")
                    .build());
        };
        return SandboxModelProxy.personalCalls(
                context,
                provider,
                beans(PersonalAttemptLeases.class, leases),
                beans(PersonalAttemptGrants.class, grants));
    }

    private static <T> ObjectProvider<T> beans(Class<T> type, @Nullable T bean) {
        var beans =
                bean == null ? new StaticListableBeanFactory() : new StaticListableBeanFactory(Map.of("bean", bean));
        return beans.getBeanProvider(type);
    }

    /** The call was refused for {@code cause} before any byte left, and the purse holds nothing for it. */
    private void assertNotSent(AttemptLease lease, PersonalCallOutcome outcome, PersonalCallOutcome.Cause cause) {
        assertThat(outcome).isEqualTo(new PersonalCallOutcome.Refused(cause));
        assertThat(providerCalls).hasValue(0);
        assertThat(personalCalls(lease)).isZero();
    }

    private Map<String, @Nullable Object> personalCall(AttemptLease lease) {
        return owner.queryForMap(
                "SELECT call_state, payer_account_id, input_tokens, output_tokens FROM llm_usage_event"
                        + " WHERE source_id = ?",
                lease.attemptId());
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
        return authorized ? MentorAuthorization.Recheck.CURRENT : MentorAuthorization.Recheck.STALE;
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
