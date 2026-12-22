package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthCallbackService;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackBots;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.SlackProperties;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectProofs;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntake;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntakeTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackHephaestusUiLinks;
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
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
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
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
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
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private CredentialReader credentialReader;

    @Autowired
    private SlackBots bots;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ModelLinkHosts linkHosts;

    @Autowired
    private WorkspaceSummaryQuery summaries;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PublicApiUrls publicApiUrls;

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
            ConnectionFixtures.reachState(admitted, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(admitted);
            slackConnection(workspace, team + "NEW", "xoxb-replacement");
        }

        var runtime = runtime(ref, key, route, action);
        var posts = new CopyOnWriteArrayList<String>();
        try (MockWebServer slackApi = slackApi(team, posts);
                var slack = new SlackMessageService(
                        new SlackCredentialProvider(connectionService, credentialReader, bots),
                        (_, _, _) -> {},
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        EgressGuards.open(),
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
            ConnectionFixtures.reachState(admitted, ConnectionState.DISCONNECTED);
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
                        new SlackCredentialProvider(connectionService, credentialReader, bots),
                        (_, _, _) -> {},
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        EgressGuards.open(),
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
                .saveAndFlush(
                        new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(null, null, null)))
                .getId());
        install(connection, team, "first-token-" + suffix);
        var binding = new Binding(workspaceId, connection, team);
        // The first question in the direct message opens the person's notice, which stands for its receipt.
        ask(binding, asker, account, dm, "100.000001");
        UUID request = ask(binding, asker, account, dm, "100.000002");
        UUID action = Objects.requireNonNull(owner.queryForObject(
                "SELECT action_id FROM mentor_effect WHERE request_id = ? AND kind = 'RECEIPT'", UUID.class, request));
        // The receipt waits a few seconds for a fast answer; this one is due now.
        owner.update("UPDATE agent_action SET next_attempt_at = clock_timestamp() WHERE id = ?", action);
        long generation = guardGeneration(connection);

        switch (change) {
            case "reinstalled" -> install(connection, team, "second-token-" + suffix);
            case "disconnected" -> {
                ConnectionFixtures.disconnect(
                        connectionLifecycle,
                        context.getBean(ConnectionErasures.class),
                        connections.findById(connection).orElseThrow(),
                        new ConnectionLifecycle.Cause(
                                "DISCONNECT", "SYSTEM", null, UUID.randomUUID().toString(), "Pinned route"),
                        strategy);
                assertThat(owner.queryForObject("SELECT count(*) FROM agent_action WHERE id = ?", Long.class, action))
                        .as("the disconnect erased the queued receipt")
                        .isZero();
            }
            default -> {}
        }

        var posts = new CopyOnWriteArrayList<String>();
        try (MockWebServer slackApi = slackApi(team, dm, asker, posts);
                var slack = new SlackMessageService(
                        new SlackCredentialProvider(connectionService, credentialReader, bots),
                        (_, _, _) -> {},
                        new SlackRateLimitTracker(new SimpleMeterRegistry()),
                        EgressGuards.open(),
                        new SlackMetrics(new SimpleMeterRegistry()),
                        new SlackProperties(slackApi.url("/").toString()))) {
            var _ = executor(slack, context.getBean(MentorEffectProofs.class)).runNow(action);
        }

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

    private Connection slackConnection(Workspace workspace, String team, String token) {
        var connection = new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, "UBOT", null, null, null));
        connection.setCredentials(new BearerToken(token, null), converter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private static MockWebServer slackApi(String team, List<String> posts) throws IOException {
        return slackApi(team, "D1", "U1", posts);
    }

    /** A direct message that holds the asker's questions in its thread, and records each post with its token. */
    private static MockWebServer slackApi(String team, String dm, String asker, List<String> posts) throws IOException {
        var server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String body = request.getBody() == null ? "" : request.getBody().utf8();
                return switch (request.getUrl().encodedPath()) {
                    case "/api/auth.test" -> json("{\"ok\":true,\"team_id\":\"" + team + "\"}");
                    case "/api/users.info" -> json("""
                                {"ok":true,"user":{"id":"%s","team_id":"%s","deleted":false,"is_restricted":false,
                                "is_ultra_restricted":false,"is_bot":false,"is_app_user":false}}
                                """.formatted(asker, team));
                    case "/api/conversations.info" ->
                        json("{\"ok\":true,\"channel\":{\"id\":\"%s\",\"is_im\":true,\"user\":\"%s\"}}"
                                .formatted(dm, asker));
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
    private void install(long connection, String team, String token) {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        when(oauth.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true, null, token, new SlackOAuthClient.OAuthV2Access.Team(team, "Team"), null, null, "U-BOT"));
        when(oauth.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        Connection current = connections.findById(connection).orElseThrow();
        var completed = strategy.finalizeConnect(ConnectionTarget.of(current.toRef()), Map.of("code", "code-" + token));
        assertThat(completed).isInstanceOf(ConnectFinalization.Completed.class);
        callbacks.completeConnection(current, (ConnectFinalization.Completed) completed, installer());
    }

    /** The member who asks administers nothing, so someone else connects Slack for the workspace. */
    private long installer() {
        var installer = new Account("Slack installer");
        installer.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(installer).getId());
    }

    private void link(long account, String slackUser, String team) {
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey(slackUser);
        identity.setProviderTeamId(team);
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
                "SELECT authorization_generation FROM connection WHERE id = ?", Long.class, connection));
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
