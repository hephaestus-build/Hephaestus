package de.tum.cit.aet.hephaestus.integration.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.RestoreScope;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.integration.core.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.integration.core.connection.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.integration.slack.SlackProperties;
import de.tum.cit.aet.hephaestus.integration.slack.credentials.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackRateLimitTracker;
import de.tum.cit.aet.hephaestus.integration.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectIntent;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * A queued mentor effect goes to the route it was admitted with: that team, direct message, parent and connection, with
 * that connection's token. The outbox, the connection rows and the Slack gateway are real; Slack and the runtime proof
 * are stand-ins.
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
        UUID action = actions.enqueue(new ActionRequest(
                ActionKind.MENTOR_EFFECT,
                workspaceId,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                null,
                3,
                null,
                null,
                new RestoreScope.SourceTime(Instant.EPOCH)));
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
        UUID action = actions.enqueue(new ActionRequest(
                ActionKind.MENTOR_EFFECT,
                workspaceId,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                null,
                3,
                null,
                null,
                new RestoreScope.SourceTime(Instant.EPOCH)));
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
                        Instant.now().plusSeconds(120),
                        "marker-" + ref.effectId()),
                // An erasure has no age limit, and this receipt is as old as the fixture's question.
                new RenderProjection.Retract(
                        new EffectRef(UUID.randomUUID()), "original-marker", "110.000001", RetractReason.ERASURE));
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

    /** A direct message that holds the asker's question in its thread, and records each post with its token. */
    private static MockWebServer slackApi(String team, List<String> posts) throws IOException {
        var server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String body = request.getBody() == null ? "" : request.getBody().utf8();
                return switch (request.getUrl().encodedPath()) {
                    case "/api/auth.test" -> json("{\"ok\":true,\"team_id\":\"" + team + "\"}");
                    case "/api/users.info" -> json("""
                                {"ok":true,"user":{"id":"U1","team_id":"%s","deleted":false,"is_restricted":false,
                                "is_ultra_restricted":false,"is_bot":false,"is_app_user":false}}
                                """.formatted(team));
                    case "/api/conversations.info" ->
                        json("{\"ok\":true,\"channel\":{\"id\":\"D1\",\"is_im\":true,\"user\":\"U1\"}}");
                    case "/api/conversations.replies" -> json("""
                            {"ok":true,"has_more":false,
                            "messages":[{"ts":"100.000001","user":"U1","thread_ts":"90.000001"}]}
                            """);
                    case "/api/chat.delete" -> {
                        posts.add(request.getHeaders().get("Authorization") + " "
                                + URLDecoder.decode(body, StandardCharsets.UTF_8));
                        yield json("{\"ok\":true,\"channel\":\"D1\",\"ts\":\"110.000001\"}");
                    }
                    case "/api/chat.postMessage" -> {
                        posts.add(request.getHeaders().get("Authorization") + " "
                                + URLDecoder.decode(body, StandardCharsets.UTF_8));
                        yield json("""
                                {"ok":true,"channel":"D1","ts":"110.000001",
                                "message":{"ts":"110.000001","thread_ts":"90.000001"}}
                                """);
                    }
                    default -> new MockResponse.Builder().code(404).build();
                };
            }
        });
        server.start();
        return server;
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
                        Instant.now().plusSeconds(120),
                        "marker-" + ref.effectId()),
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
