package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceCleanupServices;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** What happens to the access token of a GitLab connection that ends, with GitLab's API faked in memory. */
class GitLabTokenAfterDisconnectIntegrationTest extends BaseIntegrationTest {
    /** No other test connects this server, so no other test holds a token of it. */
    private static final String ORIGIN = "https://gitlab-token-end.example.test";

    /** Another name of the same GitLab. */
    private static final String SECOND_ORIGIN = "https://gitlab-token-end-second.example.test";

    private static final PublicApiUrls RECEIVER =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test")));

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ConnectionProvisioning provisioning;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final String token = "glpat-" + UUID.randomUUID();

    /** What Hephaestus asked GitLab to change, in this order. */
    private final List<String> changes = new CopyOnWriteArrayList<>();

    private final Map<Long, Long> hooks = new ConcurrentHashMap<>();
    private final Set<String> ended = new HashSet<>();
    private final Set<Long> connected = new HashSet<>();
    private Runnable answerToRevoke = () -> {};
    private Runnable duringWebhookRemoval = () -> {};
    private Runnable duringTokenCheck = () -> {};
    private final RestoreHold recovery = mock(RestoreHold.class);
    private boolean addressConfirmed = true;

    private ProviderResourceCleanupServices services;
    private ProviderResourceCleanupDispatcher dispatcher;

    @BeforeEach
    void fakeGitLab() {
        var webhookClient = mock(GitLabWebhookClient.class);
        when(webhookClient.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> {
                    requireAccepted(call.getArgument(1));
                    Long hook = hooks.get(call.<Long>getArgument(2));
                    return hook == null ? List.of() : List.of(new WebhookInfo(hook, hookUrl()));
                });
        when(webhookClient.deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    duringWebhookRemoval.run();
                    changes.add("webhook");
                    hooks.remove(call.<Long>getArgument(2));
                    return true;
                });
        var tokenClient = mock(GitLabTokenRotationClient.class);
        when(tokenClient.probe(any())).thenAnswer(call -> {
            duringTokenCheck.run();
            requireAccepted(call.getArgument(0, Credentials.class).token());
            return new TokenInfo(1L, 2L, null);
        });
        when(tokenClient.revokeToken(any(), any())).thenAnswer(call -> {
            call.getArgument(1, ProviderWriteGuard.class).requireAllowed("gitlab.token.revoke");
            String sent = call.getArgument(0, Credentials.class).token();
            changes.add(sent);
            answerToRevoke.run();
            ended.add(sent);
            return true;
        });
        var clients = new StaticListableBeanFactory(Map.of("webhooks", webhookClient, "tokens", tokenClient));
        connections = fixtureSql.asWorkspaceCaller(connections);
        services = new ProviderResourceCleanupServices(
                beans,
                Objects.requireNonNull(entities),
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                resources -> new GitLabResourceAdapter(
                        clients.getBeanProvider(GitLabWebhookClient.class),
                        clients.getBeanProvider(GitLabTokenRotationClient.class),
                        resources,
                        new InstanceWebhooksFixture(RECEIVER)),
                changesWhen(() -> addressConfirmed),
                Clock.systemUTC());
        dispatcher = services.dispatcher(changesWhen(() -> addressConfirmed), recovery, new SimpleMeterRegistry());
    }

    /** An active connection of this server that stays would be compared with the token of the next test. */
    @AfterEach
    void endWhatIsConnected() {
        for (long id : connected) {
            jdbc.update(
                    "DELETE FROM provider_resource_operation WHERE id IN"
                            + " (SELECT operation_id FROM provider_resource_operation_owner WHERE connection_id = ?)",
                    id);
            jdbc.update("UPDATE connection SET state = 'DISCONNECTED' WHERE id = ?", id);
        }
    }

    @Test
    void shouldRevokeTheTokenAfterTheWebhookWhenNoOtherConnectionHoldsIt() {
        Connection owner = connect(true);
        disconnect(owner);
        assertThat(states(owner)).hasSize(2);

        dispatchToken(owner);
        assertThat(changes).as("the webhook still needs the token").isEmpty();
        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook", token);
        assertThat(states(owner)).isEmpty();
    }

    @Test
    void shouldRemoveTheWebhookFirstWhenTheWorkspaceIsRemoved() {
        Connection owner = connect(true);
        disconnect(owner);

        dispatcher.removeNow(owner.getWorkspaceId(), owner.getId(), Instant.MAX);

        assertThat(changes).containsExactly("webhook", token);
    }

    /** The wake of the token can come at any moment. One that comes too early must not cost the removal its only turn. */
    @Test
    void shouldRevokeTheTokenWhenItsWakeCameDuringTheRemovalOfTheWebhook() {
        Connection owner = connect(true);
        disconnect(owner);
        duringWebhookRemoval = () -> dispatchToken(owner);

        dispatcher.removeNow(owner.getWorkspaceId(), owner.getId(), Instant.MAX);

        assertThat(changes).containsExactly("webhook", token);
    }

    /** The first wake of the token can come before the webhook is gone, and then it starts nothing. */
    @Test
    void shouldWakeTheTokenWhenTheRemovalOfItsWebhookEnds() {
        Connection owner = connect(true);
        disconnect(owner);
        services.published.clear();

        dispatcher.dispatch(operation(owner, false));

        assertThat(changes).containsExactly("webhook");
        assertThat(services.published).containsExactly(new ProviderResourceCleanupRequested(operation(owner, true)));
    }

    @Test
    void shouldWaitForAWebhookRemovalThatItsWakeStarted() throws Exception {
        Connection owner = connect(true);
        disconnect(owner);
        var sent = new CountDownLatch(1);
        Thread remover = Thread.currentThread();
        // GitLab answers only when the removal waits, so a removal that does not wait ends before the webhook is gone.
        duringWebhookRemoval = () -> {
            sent.countDown();
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> Arrays.stream(remover.getStackTrace())
                            .anyMatch(frame ->
                                    frame.getClassName().equals(ProviderResourceCleanupDispatcher.class.getName())
                                            && frame.getMethodName().equals("pause")));
        };
        UUID webhook = operation(owner, false);
        var wake = CompletableFuture.runAsync(OrganizationJobs.capture(() -> dispatcher.dispatch(webhook)));
        assertThat(sent.await(20, TimeUnit.SECONDS)).isTrue();

        dispatcher.removeNow(
                owner.getWorkspaceId(), owner.getId(), Instant.now().plusSeconds(20));

        assertThat(changes).containsExactly("webhook", token);
        wake.get(20, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NEEDS_AUTHORIZATION", "CONFIRMATION_REQUIRED"})
    void shouldNotWaitForAWebhookThatHephaestusCannotRemove(String state) {
        Connection owner = connect(true);
        disconnect(owner);
        jdbc.update("UPDATE provider_resource_operation SET state = ? WHERE id = ?", state, operation(owner, false));

        dispatchToken(owner);

        assertThat(changes).containsExactly(token);
    }

    @Test
    void shouldNotRevokeATokenThatAnEndedConnectionNeedsForItsWebhook() {
        Connection ended = connect(true);
        Connection owner = connect(true);
        disconnect(ended);

        disconnect(owner);
        dispatchAll(owner);
        dispatchAll(ended);

        assertThat(changes).containsExactly("webhook", "webhook");
        assertThat(states(owner)).isEmpty();
    }

    /** A server of an earlier version does not know the removal, so it can store the token again. */
    @Test
    void shouldNotRevokeATokenThatAnotherWorkspaceStoredSinceTheDisconnect() {
        Connection owner = connect(true);
        disconnect(owner);
        connect(true);

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).containsExactly("NEEDS_AUTHORIZATION");
    }

    @Test
    void shouldNotRevokeATokenThatAnotherWorkspaceUses() {
        Connection owner = connect(true);
        Connection other = connect(true, converter);

        disconnect(owner);
        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).isEmpty();

        disconnect(other);
        dispatchAll(other);
        assertThat(changes).as("the last holder ends it").containsExactly("webhook", "webhook", token);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotRevokeATokenThatAnotherWorkspaceUsesUnderAnotherNameOfTheServer(boolean sinceTheDisconnect) {
        Connection owner = connect(true);
        if (!sinceTheDisconnect) connect(true, converter, SECOND_ORIGIN);
        disconnect(owner);
        if (sinceTheDisconnect) connect(true, converter, SECOND_ORIGIN);

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook");
    }

    /** Else one unreadable token would keep the tokens of every server. */
    @Test
    void shouldRevokeATokenWhileATokenOfAnotherServerCannotBeRead() {
        Connection owner = connect(true);
        connect(true, new CredentialBundleConverter("fedcba9876543210fedcba9876543210"), SECOND_ORIGIN);

        disconnect(owner);
        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook", token);
    }

    /** A server of an earlier version can connect the same connection again with the same token. */
    @Test
    void shouldNotRevokeTheTokenOfAConnectionThatIsActiveAgain() {
        Connection owner = connect(true);
        disconnect(owner);
        dispatcher.dispatch(operation(owner, false));
        in(owner).executeWithoutResult(status -> ConnectionFixtures.reachState(current(owner), ConnectionState.ACTIVE));

        dispatchToken(owner);

        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).containsExactly("NEEDS_AUTHORIZATION");
    }

    /** The digest beside a token can be of an earlier one, so it does not tell that the token is another. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotRevokeATokenWhileTheTokenOfAnotherWorkspaceCannotBeRead(boolean oldDigest) {
        Connection owner = connect(true);
        Connection other = connect(true, new CredentialBundleConverter("fedcba9876543210fedcba9876543210"));
        if (oldDigest)
            jdbc.update("UPDATE connection SET token_digest = ? WHERE id = ?", "0".repeat(64), other.getId());

        disconnect(owner);
        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook");
    }

    /** Null: GitLab did not say whose token it is, or an earlier version looked at it. */
    @ParameterizedTest
    @ValueSource(booleans = false)
    @NullSource
    void shouldNotRevokeATokenThatIsNotKnownAsAGroupOrProjectToken(@Nullable Boolean issuedToBot) {
        Connection owner = connect(issuedToBot);

        disconnect(owner);
        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404})
    void shouldKeepTheTokenListedAndNotAskAgainWhenGitLabRefuses(int status) {
        answerToRevoke = () -> {
            throw answer(status);
        };
        Connection owner = connect(true);
        disconnect(owner);
        dispatchAll(owner);
        assertThat(current(owner).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(states(owner)).containsExactly("NEEDS_AUTHORIZATION");

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook", token);
        assertThat(states(owner)).containsExactly("NEEDS_AUTHORIZATION");
    }

    /** Else the page would announce a request that Hephaestus never sends again. */
    @ParameterizedTest
    @CsvSource({"403, NEEDS_AUTHORIZATION", "502, AWAITING_CONFIRMATION"})
    void shouldKeepTheOutcomeOfTheRequestWhenALaterCheckFails(int status, String outcome) {
        answerToRevoke = () -> {
            throw answer(status);
        };
        Connection owner = connect(true);
        disconnect(owner);
        dispatchAll(owner);
        assertThat(states(owner)).containsExactly(outcome);
        duringTokenCheck = () -> {
            throw new IllegalStateException("The answer cannot be read");
        };

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook", token);
        assertThat(states(owner)).containsExactly(outcome);
    }

    @Test
    void shouldTakeATokenThatGitLabNoLongerAcceptsAsEndedAfterALostAnswer() {
        answerToRevoke = () -> {
            ended.add(token);
            throw answer(502);
        };
        Connection owner = connect(true);
        disconnect(owner);
        dispatchAll(owner);
        assertThat(states(owner)).containsExactly("AWAITING_CONFIRMATION");

        dispatchAll(owner);

        assertThat(changes).as("one request").containsExactly("webhook", token);
        assertThat(states(owner)).isEmpty();
    }

    @Test
    void shouldNotRepeatALostRequestWhileGitLabStillAcceptsTheToken() {
        answerToRevoke = () -> {
            throw answer(502);
        };
        Connection owner = connect(true);
        disconnect(owner);
        dispatchAll(owner);
        answerToRevoke = () -> {};

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook", token);
        assertThat(states(owner)).containsExactly("AWAITING_CONFIRMATION");
    }

    @Test
    void shouldSendTheRequestAgainOnlyAfterGitLabRefusedItForTheRateLimit() {
        answerToRevoke = () -> {
            throw new ThrottleException(Instant.now());
        };
        Connection owner = connect(true);
        disconnect(owner);
        dispatchAll(owner);
        assertThat(states(owner)).containsExactly("AWAITING_CONFIRMATION");
        answerToRevoke = () -> {};

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook", token, token);
        assertThat(states(owner)).isEmpty();
    }

    @Test
    void shouldHoldTheTokenInRestoreHoldAndRevokeItAfterwards() {
        when(recovery.isUp()).thenReturn(true);
        Connection owner = connect(true);
        disconnect(owner);

        dispatchAll(owner);
        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).containsExactly("PENDING");

        when(recovery.isUp()).thenReturn(false);
        dispatchAll(owner);
        assertThat(changes).containsExactly("webhook", token);
    }

    /** Nothing can revoke the token without the key, so the page must tell a person to do it. */
    @Test
    void shouldLeaveTheTokenToAPersonWhenTheKeyIsGoneInRestoreHold() {
        when(recovery.isUp()).thenReturn(true);
        Connection owner = connect(true);
        disconnect(owner);
        dispatchAll(owner);
        assertThat(states(owner)).containsExactly("PENDING");

        jdbc.update(
                "UPDATE connection SET credentials_encrypted = NULL, credentials_alg = NULL,"
                        + " credentials_key_version = NULL, token_digest = NULL WHERE id = ?",
                owner.getId());
        dispatchToken(owner);

        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).containsExactly("NEEDS_AUTHORIZATION");
    }

    /** The restore hold starts after the claim, in the moment before the request. */
    @Test
    void shouldHoldTheTokenWhenRestoreHoldStartsDuringTheAttempt() {
        var hold = mock(RestoreHold.class);
        when(hold.isUp()).thenReturn(false, true);
        var engaging = services.dispatcher(changesWhen(() -> true), hold, new SimpleMeterRegistry());
        Connection owner = connect(true);
        disconnect(owner);
        dispatcher.dispatch(operation(owner, false));

        engaging.dispatch(operation(owner, true));

        verify(hold, times(2)).isUp();
        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).containsExactly("PENDING");
    }

    @Test
    void shouldHoldTheTokenUntilThePublicAddressIsConfirmed() {
        addressConfirmed = false;
        Connection owner = connect(true);
        disconnect(owner);

        dispatchAll(owner);
        assertThat(changes).isEmpty();

        addressConfirmed = true;
        dispatchAll(owner);
        assertThat(changes).containsExactly("webhook", token);
    }

    @Test
    void shouldNotRevokeANewTokenThatWasStoredInTheMeantime() {
        Connection owner = connect(true);
        disconnect(owner);
        in(owner).executeWithoutResult(status -> {
            Connection stored = current(owner);
            stored.setCredentials(new BearerToken("glpat-new-" + UUID.randomUUID(), null), converter);
            connections.saveAndFlush(stored);
        });

        dispatchAll(owner);

        assertThat(changes).containsExactly("webhook");
        assertThat(states(owner)).containsExactly("NEEDS_AUTHORIZATION");
    }

    @Test
    void shouldNotLetAnotherWorkspaceConnectATokenThatIsAboutToEnd() {
        Connection owner = connect(true);
        disconnect(owner);

        assertThatThrownBy(() -> requireAdoptable(owner)).isInstanceOf(ResponseStatusException.class);

        dispatchAll(owner);
        requireAdoptable(owner);
    }

    @Test
    void shouldNotLetAnotherWorkspaceAddATokenThatIsAboutToEnd() {
        Connection owner = connect(true);
        disconnect(owner);
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("token-end-" + UUID.randomUUID()));
        var config = new GitLabConfig(ORIGIN, id(), null);

        assertThatThrownBy(() -> fixtureSql
                        .transactionsOf(workspace.getId())
                        .executeWithoutResult(status ->
                                provisioning.addSource(workspace.getId(), config, "Group", token, "new-workspace")))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM connection WHERE workspace_id = ?", Integer.class, workspace.getId()))
                .isZero();
    }

    @Test
    void shouldLetAPersonalTokenConnectAgain() {
        Connection owner = connect(false);
        disconnect(owner);

        requireAdoptable(owner);

        assertThat(states(owner)).hasSize(1);
    }

    private void requireAdoptable(Connection owner) {
        in(owner)
                .executeWithoutResult(status -> services.adoption.requireAdoptable(
                        new ConnectionTarget(IntegrationKind.GITLAB, owner.getWorkspaceId(), null),
                        new GitLabConfig(ORIGIN, id(), null),
                        new BearerToken(token, null)));
    }

    private Connection connect(@Nullable Boolean issuedToBot) {
        return connect(issuedToBot, converter);
    }

    private Connection connect(@Nullable Boolean issuedToBot, CredentialBundleConverter writer) {
        return connect(issuedToBot, writer, ORIGIN);
    }

    /** A second connection stores no digest, because the index refuses it. The comparison reads the token itself. */
    private Connection connect(@Nullable Boolean issuedToBot, CredentialBundleConverter writer, String origin) {
        long group = id();
        long hook = id();
        hooks.put(group, hook);
        boolean first = connected.isEmpty();
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("token-end-" + UUID.randomUUID()));
        Connection owner = Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> {
                    var config = new GitLabConfig(origin, group, new TokenMetadata(null, Instant.EPOCH, issuedToBot));
                    var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);
                    connection.setCredentials(new BearerToken(token, null), writer);
                    if (!first) ConnectionFixtures.forgetToken(connection);
                    ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
                    connection = connections.saveAndFlush(connection);
                    webhooks.replace(
                            connection,
                            WebhookSet.NONE,
                            ConnectionWebhookFixtures.groupHook(hook, ProviderResource.fingerprint(hookUrl())));
                    return connection;
                }));
        connected.add(owner.getId());
        return owner;
    }

    /** The steps of the admin's disconnect that this test needs; the lifecycle runs them in this order. */
    private void disconnect(Connection owner) {
        in(owner).executeWithoutResult(status -> {
            Connection stored = current(owner);
            services.registrations.requestRemoval(stored);
            services.registrations.forgetHooks(stored);
            ConnectionFixtures.reachState(stored, ConnectionState.DISCONNECTED);
        });
    }

    private TransactionTemplate in(Connection owner) {
        return fixtureSql.transactionsOf(owner.getWorkspaceId());
    }

    private Connection current(Connection owner) {
        return connections
                .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                .orElseThrow();
    }

    /** Makes each removal due, and runs it, the webhook first. */
    private void dispatchAll(Connection owner) {
        var removals = Objects.requireNonNull(
                in(owner).execute(status -> services.operations.progressOf(owner.getWorkspaceId(), owner.getId())));
        for (var removal : removals) {
            makeDue(removal.id());
            dispatcher.dispatch(removal.id());
        }
    }

    private void dispatchToken(Connection owner) {
        dispatcher.dispatch(operation(owner, true));
    }

    private void makeDue(UUID id) {
        jdbc.update("UPDATE provider_resource_operation SET next_attempt_at = created_at WHERE id = ?", id);
    }

    private UUID operation(Connection owner, boolean ofToken) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT r.id FROM provider_resource_operation r JOIN provider_resource_operation_owner c"
                        + " ON c.operation_id = r.id WHERE c.workspace_id = ? AND c.connection_id = ?"
                        + " AND (r.resource_type = ?) = ?",
                UUID.class,
                owner.getWorkspaceId(),
                owner.getId(),
                ResourceType.BOT_TOKEN.name(),
                ofToken));
    }

    private List<@Nullable String> states(Connection owner) {
        return jdbc.queryForList(
                "SELECT r.state FROM provider_resource_operation r JOIN provider_resource_operation_owner c"
                        + " ON c.operation_id = r.id WHERE c.workspace_id = ? AND c.connection_id = ?",
                String.class,
                owner.getWorkspaceId(),
                owner.getId());
    }

    /** The webhook posts to the address of the organization. */
    private static String hookUrl() {
        return RECEIVER.originUri("/webhooks/gitlab/connections/5/key/route").toString();
    }

    private void requireAccepted(String sent) {
        if (ended.contains(sent)) throw answer(401);
    }

    private static WebClientResponseException answer(int status) {
        return WebClientResponseException.create(status, "answer", HttpHeaders.EMPTY, new byte[0], null);
    }

    private static long id() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }
}
