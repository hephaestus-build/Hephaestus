package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthCallbackService;
import de.tum.cit.aet.hephaestus.connections.slack.credentials.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectProofs;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntake;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntakeTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackProperties;
import de.tum.cit.aet.hephaestus.mentor.slack.connect.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.mentor.slack.connect.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackRateLimitTracker;
import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectIntent;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * A queued mentor effect goes to the route it was admitted with: that team, direct message, parent and connection, with
 * that connection's token. The outbox, the connection rows and the Slack gateway are real; Slack is a stand-in. The
 * first two cases also stand in for the runtime proof. The binding-generation case runs the server's own intake, proof
 * and authorization, with the product's OAuth completion and disconnect.
 */
class MentorSlackPinnedRouteIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentActions actions;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private CredentialReader credentialReader;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ModelLinkHosts linkHosts;

    @Autowired
    private WorkspaceSummaryQuery summaries;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MentorIntake intake;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private OAuthCallbackService callbacks;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private SlackOAuthClient oauth;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @AfterEach
    void forgetTheTokenExchange() {
        reset(oauth);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPostOnlyOnTheRouteTheEffectWasAdmittedWith(boolean connectionReplaced) throws IOException {
        Workspace workspace =
                workspaceRepository.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("pin-" + UUID.randomUUID()));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        String team = "T" + UUID.randomUUID().toString().replace("-", "");
        Connection admitted = slackConnection(workspace, team, "xoxb-admitted");
        var ref = new EffectRef(UUID.randomUUID());
        String key = "test-route:" + ref.effectId();
        var route = new Route(
                Transport.SLACK,
                team,
                "D1",
                "90.000001",
                "100.000001",
                workspaceId,
                Objects.requireNonNull(admitted.getId()),
                9L,
                "U1");
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                workspaceId,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));
        if (connectionReplaced) {
            // The workspace's Slack connection changes after the effect was queued.
            ConnectionFixtures.reachState(admitted, IntegrationState.UNINSTALLED);
            connections.saveAndFlush(admitted);
            slackConnection(workspace, team + "NEW", "xoxb-replacement");
        }

        var runtime = runtime(ref, key, route, action);
        var posts = new CopyOnWriteArrayList<String>();
        try (MockWebServer slackApi = slackApi(team, posts);
                var slack = new SlackMessageService(
                        new SlackCredentialProvider(connectionService, credentialReader),
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        new OutboundEgressGuard(() -> false, () -> false),
                        new SlackMetrics(new SimpleMeterRegistry()),
                        new SlackProperties(slackApi.url("/").toString()))) {
            assertThat(executor(slack, runtime).runNow(action)).isPresent();
        }

        if (connectionReplaced) {
            assertThat(posts).isEmpty();
            verify(runtime).settleAction(action, new EffectOutcome.Refused("READERS_UNPROVEN"));
        } else {
            assertThat(posts)
                    .singleElement()
                    .asString()
                    .startsWith("Bearer xoxb-admitted ")
                    .contains("channel=D1", "thread_ts=90.000001");
            verify(runtime).settleAction(action, new EffectOutcome.Delivered("110.000001"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"same connection", "replaced connection", "refused at the fence"})
    void shouldDeleteOnlyOnTheRouteTheOriginalWasPostedOn(String state) throws IOException {
        boolean connectionReplaced = state.equals("replaced connection");
        boolean refusedAtTheFence = state.equals("refused at the fence");
        Workspace workspace =
                workspaceRepository.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("pin-" + UUID.randomUUID()));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        String team = "T" + UUID.randomUUID().toString().replace("-", "");
        Connection admitted = slackConnection(workspace, team, "xoxb-admitted");
        var ref = new EffectRef(UUID.randomUUID());
        String key = "retract:" + ref.effectId();
        var route = new Route(
                Transport.SLACK,
                team,
                "D1",
                "90.000001",
                "100.000001",
                workspaceId,
                Objects.requireNonNull(admitted.getId()),
                9L,
                "U1");
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                workspaceId,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));
        if (connectionReplaced) {
            ConnectionFixtures.reachState(admitted, IntegrationState.UNINSTALLED);
            connections.saveAndFlush(admitted);
            slackConnection(workspace, team + "NEW", "xoxb-replacement");
        }
        var allowed = new Proof.Allowed(
                new EffectIntent(
                        ref,
                        key,
                        EffectKind.RETRACT,
                        new RequestRef(UUID.randomUUID(), 1),
                        new Audience(Transport.SLACK, route.connectionId(), "D1", "90.000001"),
                        route,
                        new ScopeStamp(
                                9L,
                                0L,
                                5L,
                                0L,
                                new AuthorityScope.Slack(route.workspaceId(), route.connectionId(), 0L, "U1")),
                        null,
                        Instant.now().plusSeconds(120)),
                // An erasure has no age limit, and this receipt is as old as the fixture's question.
                new RenderProjection.Retract(
                        new EffectRef(UUID.randomUUID()), "original-key", "110.000001", RetractReason.ERASURE));
        MentorEffectProof runtime = mock();
        when(runtime.observationTarget(ref))
                .thenAnswer(call -> Optional.of(new ObservationTarget(
                        ref,
                        route,
                        EffectKind.RETRACT,
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT lease_epoch FROM agent_action WHERE id = ?", Long.class, action)),
                        5L)));
        if (refusedAtTheFence) {
            when(runtime.check(any(), any())).thenReturn(allowed, new Proof.Refused(ProofRefusal.STOPPED));
        } else {
            when(runtime.check(any(), any())).thenReturn(allowed);
        }

        var writes = new CopyOnWriteArrayList<String>();
        try (MockWebServer slackApi = slackApi(team, writes);
                var slack = new SlackMessageService(
                        new SlackCredentialProvider(connectionService, credentialReader),
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        new OutboundEgressGuard(() -> false, () -> false),
                        new SlackMetrics(new SimpleMeterRegistry()),
                        new SlackProperties(slackApi.url("/").toString()))) {
            assertThat(executor(slack, runtime).runNow(action)).isPresent();
        }

        if (connectionReplaced || refusedAtTheFence) {
            assertThat(writes).isEmpty();
            verify(runtime)
                    .settleAction(action, new EffectOutcome.Refused(connectionReplaced ? "NO_CONNECTION" : "STOPPED"));
        } else {
            assertThat(writes)
                    .singleElement()
                    .asString()
                    .startsWith("Bearer xoxb-admitted ")
                    .contains("channel=D1", "ts=110.000001");
            verify(runtime).settleAction(action, new EffectOutcome.Delivered("110.000001"));
        }
    }

    /**
     * A reinstall or a disconnect of the Slack connection after a question was admitted: its queued receipt is not
     * posted (#4957). A reinstall keeps the team, so the route still binds; the wire proof refuses it, as the binding
     * generation that intake stamped is no longer current. A disconnect erases the outbox with the connection's data.
     * Without either, the receipt goes to the full route that intake pinned: team, workspace, connection, account,
     * direct message, thread and asker.
     */
    @ParameterizedTest
    @ValueSource(strings = {"unchanged", "reinstalled", "disconnected"})
    void shouldPostNothingAfterTheBindingGenerationAdvances(String change) throws IOException {
        DueReceipt receipt = dueReceipt();
        String suffix = receipt.suffix();
        String team = receipt.team();
        String asker = receipt.asker();
        String dm = receipt.dm();
        long workspaceId = receipt.workspaceId();
        long account = receipt.account();
        long connection = receipt.connection();
        UUID action = receipt.action();
        long generation = guardGeneration(connection);

        switch (change) {
            case "reinstalled" -> install(connection, team, account, "second-token-" + suffix);
            case "disconnected" -> {
                connectionService.disconnect(
                        connections.findById(connection).orElseThrow(),
                        new ConnectionService.TransitionRequest(
                                IntegrationState.UNINSTALLED,
                                "DISCONNECT",
                                "SYSTEM",
                                null,
                                UUID.randomUUID().toString(),
                                "Pinned route"),
                        strategy);
                assertThat(owner.queryForObject("SELECT count(*) FROM agent_action WHERE id = ?", Long.class, action))
                        .as("the disconnect erased the queued receipt")
                        .isZero();
            }
            default -> {}
        }

        var posts = new CopyOnWriteArrayList<String>();
        run(receipt, context.getBean(MentorEffectProofs.class), posts);

        switch (change) {
            case "unchanged" -> {
                assertThat(guardGeneration(connection)).isEqualTo(generation);
                assertThat(owner.queryForMap("""
                                SELECT workspace_id, account_id, route_team_id, route_connection_id,
                                       route_linked_account_id, route_channel_id, route_outbound_parent,
                                       route_source_ts, route_native_asker_id, outcome
                                FROM mentor_effect WHERE action_id = ?
                                """, action))
                        .containsExactlyInAnyOrderEntriesOf(Map.of(
                                "workspace_id", workspaceId,
                                "account_id", account,
                                "route_team_id", team,
                                "route_connection_id", connection,
                                "route_linked_account_id", account,
                                "route_channel_id", dm,
                                "route_outbound_parent", "90.000001",
                                "route_source_ts", "100.000002",
                                "route_native_asker_id", asker,
                                "outcome", "DELIVERED"));
                assertThat(posts)
                        .singleElement()
                        .asString()
                        .startsWith("Bearer first-token-" + suffix + " ")
                        .contains("channel=" + dm, "thread_ts=90.000001");
            }
            case "reinstalled" -> {
                assertThat(guardGeneration(connection)).isGreaterThan(generation);
                assertThat(posts).isEmpty();
                assertThat(owner.queryForMap(
                                "SELECT outcome, outcome_reason FROM mentor_effect WHERE action_id = ?", action))
                        .containsEntry("outcome", "REFUSED")
                        .containsEntry("outcome_reason", ProofRefusal.AUTHORIZATION_CHANGED.name());
                assertThat(owner.queryForMap("SELECT state, stop_reason FROM agent_action WHERE id = ?", action))
                        .containsEntry("state", "CANCELLED")
                        .containsEntry("stop_reason", "WITHDRAWN");
            }
            default -> {
                assertThat(guardGeneration(connection)).isGreaterThan(generation);
                assertThat(posts).isEmpty();
            }
        }
    }

    /**
     * The asker leaves the workspace on another connection after the send proved its authority and before its write
     * marker (#4907). The leave holds the workspace guard first: the fence writes no marker and posts nothing. Once the
     * leave commits, the next attempt reads the authority again and refuses.
     */
    @Test
    void shouldWriteNoMarkerWhenTheAskerLeavesBeforeTheFence() throws Exception {
        DueReceipt receipt = dueReceipt();
        var posts = new CopyOnWriteArrayList<String>();
        var leaving = new AtomicReference<HeldTransaction>();
        var atTheFence = beforeTheFence(
                () -> leaving.set(HeldTransaction.holdIn(
                        new TransactionTemplate(transactions),
                        jdbc,
                        () -> memberships.leave(receipt.workspaceId(), receipt.account()))),
                () -> {});

        try {
            run(receipt, atTheFence, posts);
            assertThat(leaving.get()).as("the send reached its fence").isNotNull();
            assertThat(posts).isEmpty();
            assertThat(markerOf(receipt)).isNull();
            assertThat(outcomeOf(receipt)).containsEntry("outcome", null);
        } finally {
            if (leaving.get() != null) leaving.get().commitAfter(CompletableFuture.completedFuture(null));
        }

        dueNow(receipt.action());
        run(receipt, context.getBean(MentorEffectProofs.class), posts);

        assertThat(posts).isEmpty();
        assertThat(markerOf(receipt)).isNull();
        assertThat(outcomeOf(receipt))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", ProofRefusal.AUTHORIZATION_CHANGED.name());
    }

    /** The other order: the fence holds the workspace guard, so the leave waits until the write marker commits. */
    @Test
    void shouldHoldALeaveUntilTheMarkerOfTheAdmittedSendCommits() throws Exception {
        DueReceipt receipt = dueReceipt();
        var posts = new CopyOnWriteArrayList<String>();
        var leave = new AtomicReference<CompletableFuture<Void>>();
        var markerWhenTheAskerLeft = new AtomicReference<@Nullable Object>();
        var atTheFence = beforeTheFence(() -> {}, () -> {
            int fence = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            leave.set(CompletableFuture.runAsync(() -> {
                memberships.leave(receipt.workspaceId(), receipt.account());
                markerWhenTheAskerLeft.set(markerOf(receipt));
            }));
            // Awaitility asks on its own thread, so on another connection than the fence's.
            Awaitility.await()
                    .atMost(Duration.ofSeconds(20))
                    .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            fence)));
            assertThat(leave.get()).as("the leave waits for the fence").isNotDone();
        });

        run(receipt, atTheFence, posts);
        leave.get().get(20, TimeUnit.SECONDS);

        assertThat(markerWhenTheAskerLeft.get()).isNotNull();
        assertThat(posts).hasSize(1);
        assertThat(outcomeOf(receipt)).containsEntry("outcome", "DELIVERED");
    }

    /**
     * The person was a full member when intake admitted the question, but Slack no longer shows that only they read the
     * direct message (#4906): nothing is posted, and the effect says that the readers are unproven.
     */
    @ParameterizedTest
    @ValueSource(strings = {"guest", "member of another organization", "shared direct message"})
    void shouldPostNothingWhenSlackDoesNotProveTheReader(String reader) throws IOException {
        DueReceipt receipt = dueReceipt();
        var posts = new CopyOnWriteArrayList<String>();

        run(receipt, context.getBean(MentorEffectProofs.class), reader, posts);

        assertThat(posts).isEmpty();
        assertThat(markerOf(receipt)).isNull();
        assertThat(outcomeOf(receipt))
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", ProofRefusal.READERS_UNPROVEN.name());
    }

    /** The asker's queued receipt, due now, on the Slack connection that the product's OAuth completion installed. */
    private record DueReceipt(
            String suffix,
            String team,
            String asker,
            String dm,
            long workspaceId,
            long account,
            long connection,
            UUID action) {}

    private DueReceipt dueReceipt() {
        String suffix =
                UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        String team = "T" + suffix;
        String asker = "U" + suffix;
        String dm = "D" + suffix;
        Workspace workspace =
                workspaceRepository.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("pin-" + UUID.randomUUID()));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        long account = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Slack asker")).getId());
        link(account, asker, team);
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
        long connection = Objects.requireNonNull(connections
                .saveAndFlush(new Connection(
                        workspace,
                        IntegrationKind.SLACK,
                        null,
                        new ConnectionConfig.SlackConfig(null, null, null, Set.of())))
                .getId());
        install(connection, team, account, "first-token-" + suffix);
        var binding = new Binding(workspaceId, connection, team);
        // The first question in the direct message opens the person's notice, which stands for its receipt.
        ask(binding, asker, account, dm, "100.000001");
        UUID request = ask(binding, asker, account, dm, "100.000002");
        UUID action = Objects.requireNonNull(owner.queryForObject(
                "SELECT action_id FROM mentor_effect WHERE request_id = ? AND kind = 'RECEIPT'", UUID.class, request));
        // The receipt waits a few seconds for a fast answer; this one is due now.
        dueNow(action);
        return new DueReceipt(suffix, team, asker, dm, workspaceId, account, connection, action);
    }

    private void dueNow(UUID action) {
        owner.update("UPDATE agent_action SET next_attempt_at = clock_timestamp() WHERE id = ?", action);
    }

    /** One attempt of the receipt's action against a Slack stand-in that records each post. */
    private void run(DueReceipt receipt, MentorEffectProof proof, List<String> posts) throws IOException {
        run(receipt, proof, "full member", posts);
    }

    private void run(DueReceipt receipt, MentorEffectProof proof, String reader, List<String> posts)
            throws IOException {
        try (MockWebServer slackApi = slackApi(receipt.team(), receipt.dm(), receipt.asker(), reader, posts);
                var slack = new SlackMessageService(
                        new SlackCredentialProvider(connectionService, credentialReader),
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        new OutboundEgressGuard(() -> false, () -> false),
                        new SlackMetrics(new SimpleMeterRegistry()),
                        new SlackProperties(slackApi.url("/").toString()))) {
            var _ = executor(slack, proof).runNow(receipt.action());
        }
    }

    /**
     * The server's own proof, with {@code before} and {@code after} around the check that the write fence makes. The
     * first check of an attempt runs before the render, the second one in the transaction of the write marker.
     */
    private MentorEffectProof beforeTheFence(ThrowingRunnable before, ThrowingRunnable after) {
        MentorEffectProof server = context.getBean(MentorEffectProofs.class);
        MentorEffectProof proof = mock(MentorEffectProof.class, delegatesTo(server));
        var checks = new AtomicInteger();
        doAnswer(call -> {
                    boolean fence = checks.incrementAndGet() == 2;
                    if (fence) before.run();
                    Proof checked = server.check(call.getArgument(0), call.getArgument(1));
                    if (fence) after.run();
                    return checked;
                })
                .when(proof)
                .check(any(), any());
        return proof;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private @Nullable Object markerOf(DueReceipt receipt) {
        return owner.queryForMap("SELECT write_started_at FROM agent_action WHERE id = ?", receipt.action())
                .get("write_started_at");
    }

    private Map<String, @Nullable Object> outcomeOf(DueReceipt receipt) {
        return owner.queryForMap(
                "SELECT outcome, outcome_reason FROM mentor_effect WHERE action_id = ?", receipt.action());
    }

    private Connection slackConnection(Workspace workspace, String team, String token) {
        var connection = new Connection(
                workspace,
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "UBOT", null, null, null, Set.of()));
        connection.setCredentials(new BearerToken(token, null), converter);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private static MockWebServer slackApi(String team, List<String> posts) throws IOException {
        return slackApi(team, "D1", "U1", posts);
    }

    /** A direct message that holds the asker's questions in its thread, and records each post with its token. */
    private static MockWebServer slackApi(String team, String dm, String asker, List<String> posts) throws IOException {
        return slackApi(team, dm, asker, "full member", posts);
    }

    /** As above, where Slack shows the reader as {@code reader}. */
    private static MockWebServer slackApi(String team, String dm, String asker, String reader, List<String> posts)
            throws IOException {
        String readerTeam = reader.equals("member of another organization") ? "E" + team : team;
        boolean guest = reader.equals("guest");
        boolean shared = reader.equals("shared direct message");
        var server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String body = request.getBody() == null ? "" : request.getBody().utf8();
                return switch (request.getUrl().encodedPath()) {
                    case "/api/auth.test" -> json("{\"ok\":true,\"team_id\":\"" + team + "\"}");
                    case "/api/users.info" -> json("""
                                {"ok":true,"user":{"id":"%s","team_id":"%s","deleted":false,"is_restricted":%s,
                                "is_ultra_restricted":false,"is_bot":false,"is_app_user":false}}
                                """.formatted(asker, readerTeam, guest));
                    case "/api/conversations.info" -> json("""
                                {"ok":true,"channel":{"id":"%s","is_im":true,"is_ext_shared":%s,"user":"%s"}}
                                """.formatted(dm, shared, asker));
                    case "/api/conversations.replies" -> json("""
                            {"ok":true,"has_more":false,
                            "messages":[{"ts":"100.000001","user":"%1$s","thread_ts":"90.000001"},
                            {"ts":"100.000002","user":"%1$s","thread_ts":"90.000001"}]}
                            """.formatted(asker));
                    case "/api/chat.delete" -> {
                        posts.add(request.getHeaders().get("Authorization") + " "
                                + URLDecoder.decode(body, StandardCharsets.UTF_8));
                        yield json("{\"ok\":true,\"channel\":\"%s\",\"ts\":\"110.000001\"}".formatted(dm));
                    }
                    case "/api/chat.postMessage" -> {
                        posts.add(request.getHeaders().get("Authorization") + " "
                                + URLDecoder.decode(body, StandardCharsets.UTF_8));
                        yield json("""
                                {"ok":true,"channel":"%s","ts":"110.000001",
                                "message":{"ts":"110.000001","thread_ts":"90.000001"}}
                                """.formatted(dm));
                    }
                    default -> new MockResponse.Builder().code(404).build();
                };
            }
        });
        server.start();
        return server;
    }

    /** The product's OAuth completion, which installs the connection or reinstalls it on the same team. */
    private void install(long connection, String team, long account, String token) {
        when(oauth.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true, null, token, new SlackOAuthClient.OAuthV2Access.Team(team, "Team"), null, null, "U-BOT"));
        when(oauth.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        Connection current = connections.findById(connection).orElseThrow();
        var ref = new IntegrationRef(
                IntegrationKind.SLACK,
                Objects.requireNonNull(current.getWorkspace().getId()),
                current.getInstanceKey(),
                connection);
        var completed = strategy.finalizeConnect(ref, Map.of("code", "code-" + token));
        assertThat(completed).isInstanceOf(ConnectFinalization.Completed.class);
        callbacks.completeConnection(current, (ConnectFinalization.Completed) completed, account);
    }

    private void link(long account, String slackUser, String team) {
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey(slackUser);
        identity.setTeamKey(team);
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        identities.saveAndFlush(identity);
    }

    /** A question in the thread under {@code 90.000001}, admitted by the server's intake; returns its request. */
    private UUID ask(Binding binding, String asker, long account, String dm, String ts) {
        String event = "e" + UUID.randomUUID();
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                IngressKind.MESSAGE,
                new ProviderEventKey(binding.connectionId(), event),
                new VerifiedActor(asker, account),
                binding,
                new Audience(Transport.SLACK, binding.connectionId(), dm, "90.000001"),
                new MessageRef(ts, ts),
                "provider-event:" + event,
                now,
                now);
        Admission admission = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> MentorIntakeTestSupport.admitToMentor(intake, envelope)));
        assertThat(admission).isInstanceOf(Admission.Admitted.class);
        return Objects.requireNonNull(((Admission.Admitted) admission).request())
                .requestId();
    }

    private long guardGeneration(long connection) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT generation FROM slack_binding_guard WHERE connection_id = ?", Long.class, connection));
    }

    private static MockResponse json(String body) {
        return new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    private MentorEffectProof runtime(EffectRef ref, String key, Route route, UUID action) {
        var allowed = new Proof.Allowed(
                new EffectIntent(
                        ref,
                        key,
                        EffectKind.RECEIPT,
                        new RequestRef(UUID.randomUUID(), 1),
                        new Audience(Transport.SLACK, route.connectionId(), "D1", "90.000001"),
                        route,
                        new ScopeStamp(
                                9L,
                                0L,
                                5L,
                                0L,
                                new AuthorityScope.Slack(route.workspaceId(), route.connectionId(), 0L, "U1")),
                        null,
                        Instant.now().plusSeconds(120)),
                new RenderProjection.FixedText(EffectKind.RECEIPT));
        MentorEffectProof runtime = mock();
        when(runtime.observationTarget(ref))
                .thenAnswer(call -> Optional.of(new ObservationTarget(
                        ref,
                        route,
                        EffectKind.RECEIPT,
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT lease_epoch FROM agent_action WHERE id = ?", Long.class, action)),
                        5L)));
        when(runtime.check(any(), any())).thenReturn(allowed);
        return runtime;
    }

    private ActionExecutor executor(SlackMessageService slack, MentorEffectProof runtime) {
        var mapper = context.getBean(ObjectMapper.class);
        SlackHephaestusUiLinks links = mock();
        return ActionTestSupport.withAdapter(
                context,
                new MentorSlackEffectAdapter(
                        provider(slack),
                        provider(links),
                        provider(runtime),
                        linkHosts,
                        summaries,
                        mapper,
                        Clock.systemUTC(),
                        transactions));
    }

    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock();
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }
}
