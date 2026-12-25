package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStates;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.slack.client.LocalSlack;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackGrants;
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
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.LocalSlackMessages;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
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
import de.tum.cit.aet.hephaestus.platform.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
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
@ResourceLock(
        value = "instance.public.address",
        mode = ResourceAccessMode.READ) // Hephaestus changes a provider only from its own address.
class MentorSlackPinnedRouteIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentActions actions;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private SlackGrants grants;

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
    private ConnectionCompletion callbacks;

    @Autowired
    private OAuthStates oauthStates;

    @Autowired
    private ProviderChangesQuery providerChanges;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Test
    void shouldPostAndDeleteOnlyOnTheRouteTheEffectWasAdmittedWith() throws IOException {
        Workspace workspace =
                workspaceRepository.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("pin-" + UUID.randomUUID()));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        String team = "T" + UUID.randomUUID().toString().replace("-", "");
        Connection admitted = slackConnection(workspace, team, "xoxb-admitted");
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

        var post = effect(route, EffectKind.RECEIPT);
        assertThat(run(team, post))
                .singleElement()
                .asString()
                .as("a post on the admitted connection")
                .startsWith("Bearer xoxb-admitted ")
                .contains("channel=D1", "thread_ts=90.000001");
        verify(post.runtime()).settleAction(post.action(), new EffectOutcome.Delivered("110.000001"));

        var delete = effect(route, EffectKind.RETRACT);
        assertThat(run(team, delete))
                .singleElement()
                .asString()
                .as("a delete on the admitted connection")
                .startsWith("Bearer xoxb-admitted ")
                .contains("channel=D1", "ts=110.000001");
        verify(delete.runtime()).settleAction(delete.action(), new EffectOutcome.Delivered("110.000001"));

        var stopped = effect(route, EffectKind.RETRACT, new Proof.Refused(ProofRefusal.STOPPED));
        assertThat(run(team, stopped)).as("a delete that its fence refuses").isEmpty();
        verify(stopped.runtime()).settleAction(stopped.action(), new EffectOutcome.Refused("STOPPED"));

        var latePost = effect(route, EffectKind.RECEIPT);
        var lateDelete = effect(route, EffectKind.RETRACT);
        // The workspace's Slack connection changes after the effects were queued.
        ConnectionFixtures.reachState(admitted, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(admitted);
        slackConnection(workspace, team + "NEW", "xoxb-replacement");

        assertThat(run(team, latePost)).as("a post on a replaced connection").isEmpty();
        verify(latePost.runtime()).settleAction(latePost.action(), new EffectOutcome.Refused("READERS_UNPROVEN"));
        assertThat(run(team, lateDelete))
                .as("a delete on a replaced connection")
                .isEmpty();
        verify(lateDelete.runtime()).settleAction(lateDelete.action(), new EffectOutcome.Refused("NO_CONNECTION"));
    }

    /** A queued effect whose runtime proof is a stand-in. */
    private record QueuedEffect(UUID action, MentorEffectProof runtime) {}

    /** Queues an effect that its proof allows, until it answers each of {@code later} in turn. */
    private QueuedEffect effect(Route route, EffectKind kind, Proof... later) {
        var ref = new EffectRef(UUID.randomUUID());
        String key = "test-route:" + ref.effectId();
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                route.workspaceId(),
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));
        return new QueuedEffect(action, runtime(ref, key, kind, route, action, later));
    }

    /** One attempt of the effect; returns what Slack was asked to write. */
    private List<String> run(String team, QueuedEffect effect) throws IOException {
        var writes = new CopyOnWriteArrayList<String>();
        try (MockWebServer slackApi = slackApi(team, writes);
                var slack = new LocalSlackMessages(grants, LocalSlack.calls(slackApi, grants))) {
            assertThat(executor(slack, effect.runtime()).runNow(effect.action()))
                    .isPresent();
        }
        return writes;
    }

    /**
     * The receipt goes to the full route that intake pinned: team, workspace, connection, account, direct message,
     * thread and asker. The person was a full member when intake admitted the question; once Slack no longer shows that
     * only they read the direct message (#4906), nothing is posted, and the effect says that the readers are unproven.
     *
     * <p>A reinstall or a disconnect of the Slack connection after a question was admitted: its queued receipt is not
     * posted (#4957). A reinstall keeps the team, so the route still binds; the wire proof refuses it, as the binding
     * generation that intake stamped is no longer current. A disconnect erases the outbox with the connection's data.
     */
    @Test
    void shouldPostAReceiptOnlyToItsProvenReaderOnTheBindingGenerationThatAdmittedIt() throws IOException {
        DueReceipt first = dueReceipt();
        String suffix = first.suffix();
        String team = first.team();
        long workspaceId = first.workspaceId();
        long account = first.account();
        long connection = first.connection();
        long generation = guardGeneration(connection);
        MentorEffectProof proofs = context.getBean(MentorEffectProofs.class);

        var posts = new CopyOnWriteArrayList<String>();
        run(first, proofs, posts);

        assertThat(guardGeneration(connection)).isEqualTo(generation);
        assertThat(owner.queryForMap("""
                        SELECT workspace_id, account_id, route_team_id, route_connection_id,
                               route_linked_account_id, route_channel_id, route_outbound_parent,
                               route_source_ts, route_native_asker_id, outcome
                        FROM mentor_effect WHERE action_id = ?
                        """, first.action()))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "workspace_id",
                        workspaceId,
                        "account_id",
                        account,
                        "route_team_id",
                        team,
                        "route_connection_id",
                        connection,
                        "route_linked_account_id",
                        account,
                        "route_channel_id",
                        first.dm(),
                        "route_outbound_parent",
                        "90.000001",
                        "route_source_ts",
                        "100.000002",
                        "route_native_asker_id",
                        first.asker(),
                        "outcome",
                        "DELIVERED"));
        assertThat(posts)
                .singleElement()
                .asString()
                .startsWith("Bearer first-token-" + suffix + " ")
                .contains("channel=" + first.dm(), "thread_ts=90.000001");

        posts.clear();
        assertUnprovenReader(anotherReceipt(first, "100.000003"), "guest", posts);
        assertUnprovenReader(anotherReceipt(first, "100.000004"), "member of another organization", posts);
        assertUnprovenReader(anotherReceipt(first, "100.000005"), "shared direct message", posts);

        DueReceipt beforeTheReinstall = anotherReceipt(first, "100.000006");
        DueReceipt beforeTheDisconnect = anotherReceipt(first, "100.000007");
        install(connection, team, "second-token-" + suffix);
        run(beforeTheReinstall, proofs, posts);

        long reinstalled = guardGeneration(connection);
        assertThat(reinstalled).as("a reinstall").isGreaterThan(generation);
        assertThat(posts).as("a reinstall").isEmpty();
        assertThat(outcomeOf(beforeTheReinstall))
                .as("a reinstall")
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", ProofRefusal.AUTHORIZATION_CHANGED.name());
        assertThat(owner.queryForMap(
                        "SELECT state, stop_reason FROM agent_action WHERE id = ?", beforeTheReinstall.action()))
                .as("a reinstall")
                .containsEntry("state", "CANCELLED")
                .containsEntry("stop_reason", "WITHDRAWN");

        ConnectionFixtures.disconnect(
                connectionLifecycle,
                context.getBean(ConnectionErasures.class),
                connections.findById(connection).orElseThrow(),
                new ConnectionLifecycle.Cause(
                        "DISCONNECT", "SYSTEM", null, UUID.randomUUID().toString(), "Pinned route"),
                slack(mock()));
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE id = ?", Long.class, beforeTheDisconnect.action()))
                .as("the disconnect erased the queued receipt")
                .isZero();
        run(beforeTheDisconnect, proofs, posts);

        assertThat(guardGeneration(connection)).as("a disconnect").isGreaterThan(reinstalled);
        assertThat(posts).as("a disconnect").isEmpty();
    }

    private void assertUnprovenReader(DueReceipt receipt, String reader, List<String> posts) throws IOException {
        run(receipt, context.getBean(MentorEffectProofs.class), reader, posts);

        assertThat(posts).as(reader).isEmpty();
        assertThat(markerOf(receipt)).as(reader).isNull();
        assertThat(outcomeOf(receipt))
                .as(reader)
                .containsEntry("outcome", "REFUSED")
                .containsEntry("outcome_reason", ProofRefusal.READERS_UNPROVEN.name());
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
            leave.set(CompletableFuture.runAsync(
                    () -> {
                        memberships.leave(receipt.workspaceId(), receipt.account());
                        markerWhenTheAskerLeft.set(markerOf(receipt));
                    },
                    Thread::startVirtualThread));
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
                .saveAndFlush(
                        new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(null, null, null)))
                .getId());
        install(connection, team, "first-token-" + suffix);
        var binding = new Binding(workspaceId, connection, team);
        // The first question in the direct message opens the person's notice, which stands for its receipt.
        ask(binding, asker, account, dm, "100.000001");
        UUID action = receiptOf(ask(binding, asker, account, dm, "100.000002"));
        return new DueReceipt(suffix, team, asker, dm, workspaceId, account, connection, action);
    }

    /** The due receipt of the asker's next question in the same thread. */
    private DueReceipt anotherReceipt(DueReceipt before, String ts) {
        var binding = new Binding(before.workspaceId(), before.connection(), before.team());
        UUID action = receiptOf(ask(binding, before.asker(), before.account(), before.dm(), ts));
        return new DueReceipt(
                before.suffix(),
                before.team(),
                before.asker(),
                before.dm(),
                before.workspaceId(),
                before.account(),
                before.connection(),
                action);
    }

    private UUID receiptOf(UUID request) {
        UUID action = Objects.requireNonNull(owner.queryForObject(
                "SELECT action_id FROM mentor_effect WHERE request_id = ? AND kind = 'RECEIPT'", UUID.class, request));
        // The receipt waits a few seconds for a fast answer; this one is due now.
        dueNow(action);
        return action;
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
                var slack = new LocalSlackMessages(grants, LocalSlack.calls(slackApi, grants))) {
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
                    case "/api/conversations.replies" ->
                        json("""
                            {"ok":true,"has_more":false,
                            "messages":[%s]}
                            """.formatted(IntStream.rangeClosed(1, 7)
                                .mapToObj(question -> """
                                    {"ts":"100.00000%d","user":"%s","thread_ts":"90.000001"}
                                    """.formatted(question, asker))
                                .collect(Collectors.joining(","))));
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
        SlackOAuthClient oauth = mock();
        when(oauth.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true, null, token, new SlackOAuthClient.OAuthV2Access.Team(team, "Team"), null, null, "U-BOT"));
        when(oauth.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        Connection current = connections.findById(connection).orElseThrow();
        var completed =
                slack(oauth).finalizeConnect(ConnectionTarget.of(current.toRef()), Map.of("code", "code-" + token));
        assertThat(completed).isInstanceOf(ConnectFinalization.Completed.class);
        callbacks.completeConnection(current, (ConnectFinalization.Completed) completed, installer());
    }

    private SlackConnectionStrategy slack(SlackOAuthClient oauth) {
        return new SlackConnectionStrategy(oauthStates, oauth, providerChanges, "client", publicApiUrls);
    }

    /** The member who asks administers nothing, so someone else connects Slack for the workspace. */
    private long installer() {
        var installer = new Account("Slack installer");
        installer.setAppRole(Account.AppRole.APP_ADMIN);
        return Objects.requireNonNull(accounts.saveAndFlush(installer).getId());
    }

    private void link(long account, String slackUser, String team) {
        IdentityProvider slack =
                IdentityProviderFixtures.provider(providers, IdentityProviderType.SLACK, "https://slack.com");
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

    private MentorEffectProof runtime(
            EffectRef ref, String key, EffectKind kind, Route route, UUID action, Proof... later) {
        var allowed = new Proof.Allowed(
                new EffectIntent(
                        ref,
                        key,
                        kind,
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
                kind == EffectKind.RETRACT
                        ? new RenderProjection.Retract(
                                new EffectRef(UUID.randomUUID()), "original-key", "110.000001", RetractReason.ERASURE)
                        : new RenderProjection.FixedText(kind));
        MentorEffectProof runtime = mock();
        when(runtime.observationTarget(ref))
                .thenAnswer(call -> Optional.of(new ObservationTarget(
                        ref,
                        route,
                        kind,
                        Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT lease_epoch FROM agent_action WHERE id = ?", Long.class, action)),
                        5L)));
        when(runtime.check(any(), any())).thenReturn(allowed, later);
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
