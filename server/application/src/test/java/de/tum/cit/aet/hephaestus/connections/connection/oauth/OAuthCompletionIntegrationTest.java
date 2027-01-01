package de.tum.cit.aet.hephaestus.connections.connection.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperation;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectAttempt;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCompletion;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.InstallationData;
import de.tum.cit.aet.hephaestus.connections.integrations.github.installation.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class OAuthCompletionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ProviderResourceOperationRepository rows;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private SlackOAuthClient client;

    @Autowired
    private ConnectionCompletion callbacks;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private Clock clock;

    @Autowired
    private SystemSecrets secrets;

    private Workspace workspace;

    private WorkFixtures.SlackApp register(Workspace target) {
        var app = WorkFixtures.slackApp(target.getId());
        app.signWith(secrets, "test");
        return app;
    }

    private Connection owner;
    private String team;
    private String token;
    private Long actorAccountId;
    private @Nullable UUID removal;

    @Autowired
    private PublicApiUrls publicApiUrls;

    @BeforeEach
    void startAConnection() {
        ensureGitHubProvider();
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        String suffix = UUID.randomUUID().toString();
        actorAccountId = Objects.requireNonNull(
                persistInstanceAdmin("connecting-" + suffix).getId());
        team = "T" + suffix.replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        token = "test-bot-token-" + suffix;
        workspace = freshWorkspace("connecting");
        var app = register(workspace);
        owner = connections.saveAndFlush(
                ConnectionFixtures.slack(workspace.getId(), new SlackConfig(null, null, null)));
        when(client.exchangeCode(any(), anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true,
                        null,
                        token,
                        new SlackOAuthClient.OAuthV2Access.Team(team, "Team"),
                        null,
                        null,
                        "U-BOT",
                        app.nativeId()));
        when(client.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
    }

    @AfterEach
    void removeOwnRemoval() {
        reset(client);
        if (removal != null) rows.deleteById(removal);
    }

    private ConnectionTarget target() {
        return new ConnectionTarget(IntegrationKind.SLACK, workspace.getId(), owner.getId(), owner.getAppId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldConnectAtTheNextAttemptAfterAFirstConnectionFailed(boolean fromAnotherWorkspace) {
        var fresh = freshWorkspace("failed");
        failFirstConnection(fresh);
        var next = fromAnotherWorkspace ? freshWorkspace("retry") : fresh;

        Connection active = callbacks.completeFirstConnection(firstAttempt(next), firstExchange(next, team));

        assertThat(active.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(rowsOfTheTeam()).isZero();
        verify(client, never()).revokeStrict(anyString(), anyString());
    }

    @Test
    void shouldStillRefuseTheTeamWhileARevocationOfItsBotCanArrive() {
        var fresh = freshWorkspace("revoked");
        failFirstConnection(fresh);
        var bot = new ProviderResource(
                IntegrationKind.SLACK, "https://slack.com", ResourceType.BOT_USER, team, "U-BOT", null);
        removal = rows.saveAndFlush(
                        new ProviderResourceOperation(bot, clock.instant().plusSeconds(3600)))
                .getId();
        var next = firstExchange(fresh, team);

        assertThatThrownBy(() -> callbacks.completeFirstConnection(firstAttempt(fresh), next))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(rows.existsById(removal)).isTrue();
        assertThat(connections.findByWorkspaceId(fresh.getId())).isEmpty();
    }

    /** Slack issued a token, but our database refuses to store the connection. */
    private void failFirstConnection(Workspace target) {
        var completed = firstExchange(target, team);
        var refused = new ConnectFinalization.Completed(
                completed.providerAccountId(), completed.credentials(), "x".repeat(300), completed.config());
        assertThatThrownBy(() -> callbacks.completeFirstConnection(firstAttempt(target), refused))
                .hasStackTraceContaining("value too long for type character varying(256)");
        assertThat(connections.findByWorkspaceId(target.getId())).isEmpty();
    }

    private Workspace freshWorkspace(String prefix) {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace(prefix + "-" + UUID.randomUUID()));
        workspaceMembershipService.createMembership(fresh, actorAccountId, Membership.WorkspaceRole.ADMIN);
        return fresh;
    }

    /** What Hephaestus holds against a new connection of the team. */
    private long rowsOfTheTeam() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM provider_resource_operation WHERE kind = 'SLACK' AND (parent_id = ? OR parent_id LIKE ? || '/%')",
                Long.class, team, team));
    }

    @Test
    void shouldHoldNothingAgainstATeamThatWasRefusedForAnotherConnection() {
        owner.setConfig(new SlackConfig(
                "T-EXISTING-" + workspace.getId(), "U-EXISTING", null, "Existing", null, null, owner.getAppId()));
        ConnectionFixtures.reachState(owner, ConnectionState.ACTIVE);
        owner = connections.saveAndFlush(owner);
        var completed = strategy.finalizeConnect(target(), Map.of("code", "code"));
        assertThat(completed).isInstanceOf(ConnectFinalization.Completed.class);
        assertThatThrownBy(() ->
                        callbacks.completeConnection(owner, (ConnectFinalization.Completed) completed, actorAccountId))
                .isInstanceOf(IllegalStateException.class);
        assertThat(rowsOfTheTeam()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void shouldLetTheLiveTeamHolderReauthorizeAfterAnotherAuthorizationWasSuperseded(
            boolean otherWorkspace, boolean legacyMetadata) {
        var heldConfig = new SlackConfig(
                team,
                legacyMetadata ? null : "U-BOT",
                legacyMetadata ? null : SlackHeldResources.tokenFingerprint(token),
                "Team",
                null,
                null,
                owner.getAppId());
        Workspace heldWorkspace = otherWorkspace
                ? workspaces.save(WorkspaceTestFixtures.activeWorkspace("held-" + UUID.randomUUID()))
                : workspace;
        Connection holder;
        if (otherWorkspace) {
            holder = ConnectionFixtures.slack(heldWorkspace.getId(), heldConfig);
        } else {
            holder = owner;
            holder.setConfig(heldConfig);
        }
        ConnectionFixtures.reachState(holder, ConnectionState.ACTIVE);
        holder.setCredentials(new BearerToken(token, null), converter);
        holder = connections.saveAndFlush(holder);
        if (!otherWorkspace) owner = holder;
        var first = (ConnectFinalization.Completed) strategy.finalizeConnect(target(), Map.of("code", "old"));
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            var edited = connections.findById(owner.getId()).orElseThrow();
            edited.setDisplayName("Changed while the provider answered");
            connections.saveAndFlush(edited);
        });
        assertThatThrownBy(() -> callbacks.completeConnection(owner, first, actorAccountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("superseded");
        var app = register(heldWorkspace);
        String replacement = "replacement-" + token;
        when(client.exchangeCode(any(), anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true,
                        null,
                        replacement,
                        new SlackOAuthClient.OAuthV2Access.Team(team, "Team"),
                        null,
                        null,
                        "U-BOT",
                        app.nativeId()));
        when(client.botIdentity(replacement)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        Connection freshHolder = connections.findById(holder.getId()).orElseThrow();
        var next = (ConnectFinalization.Completed) strategy.finalizeConnect(
                new ConnectionTarget(IntegrationKind.SLACK, heldWorkspace.getId(), freshHolder.getId(), app.id()),
                Map.of("code", "new"));
        Connection active = callbacks.completeConnection(freshHolder, next, actorAccountId);
        assertThat(active.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(((SlackConfig) active.getConfig()).botTokenFingerprint())
                .isEqualTo(SlackHeldResources.tokenFingerprint(replacement));
        assertThat(rowsOfTheTeam()).isZero();
        verify(client, never()).revokeStrict(anyString(), anyString());
    }

    @Test
    void shouldRetryTheSameGitHubInstallationAfterALocalAdoptionRollback() {
        long installation = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 1) + 1;
        var verified = verifiedInstallation(workspace, installation);
        var config = installationConfig(workspace, installation);
        Connection github = connections.saveAndFlush(new Connection(workspace.getId(), IntegrationKind.GITHUB, config));
        String key = Long.toString(installation);
        assertThatThrownBy(() -> callbacks.completeConnection(
                        github,
                        new ConnectFinalization.Completed(key, null, "x".repeat(300), config, verified),
                        actorAccountId))
                .hasStackTraceContaining("value too long for type character varying(256)");
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation WHERE kind = 'GITHUB' AND resource_id = ?",
                        Long.class,
                        key))
                .isZero();
        Connection active = callbacks.completeConnection(
                connections.findById(github.getId()).orElseThrow(),
                new ConnectFinalization.Completed(key, null, "GitHub", config, verified),
                actorAccountId);
        assertThat(active.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(active.getProviderAccountId()).isEqualTo(key);
    }

    @Test
    void shouldCreateTheFirstConnectionWhenSlackHasConfirmedTheTeam() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("first-" + UUID.randomUUID()));
        var completed = firstExchange(fresh, team);
        assertThat(connections.findByWorkspaceId(fresh.getId())).isEmpty();

        Connection active = callbacks.completeFirstConnection(firstAttempt(fresh), completed);

        assertThat(active.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(active.getProviderAccountId()).isEqualTo(team);
        assertThat(connections.findByWorkspaceId(fresh.getId()))
                .extracting(Connection::getId)
                .containsExactly(active.getId());
    }

    @Test
    void shouldRefuseAFirstConnectionWhenAnotherConnectionEndedMeanwhile() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("ended-" + UUID.randomUUID()));
        var attempt = firstAttempt(fresh);
        var completed = firstExchange(fresh, team);
        var other = ConnectionFixtures.slack(fresh.getId(), new SlackConfig(team, "U-BOT", null, "Team", null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        ConnectionFixtures.reachState(other, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(other);

        assertThatThrownBy(() -> callbacks.completeFirstConnection(attempt, completed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("superseded");

        assertThat(connections.findByWorkspaceId(fresh.getId()))
                .extracting(Connection::getState)
                .containsExactly(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldConnectOneTeamWhenTwoFirstConnectionsFinishAtOnce() throws Exception {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("race-" + UUID.randomUUID()));
        var attempt = firstAttempt(fresh);
        var completions = List.of(firstExchange(fresh, team), firstExchange(fresh, team + "B"));
        var start = new CountDownLatch(1);
        var outcomes = new HashMap<ConnectFinalization.Completed, Boolean>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var running = new HashMap<ConnectFinalization.Completed, Future<Boolean>>();
            for (var completed : completions) {
                running.put(completed, pool.submit(() -> {
                    start.await();
                    try {
                        callbacks.completeFirstConnection(attempt, completed);
                        return true;
                    } catch (IllegalStateException refused) {
                        return false;
                    }
                }));
            }
            start.countDown();
            for (var entry : running.entrySet())
                outcomes.put(entry.getKey(), entry.getValue().get(30, TimeUnit.SECONDS));
        }

        assertThat(outcomes.values()).containsExactlyInAnyOrder(true, false);
        for (var completed : completions) {
            if (Boolean.TRUE.equals(outcomes.get(completed))) {
                assertThat(connections.findByWorkspaceId(fresh.getId()))
                        .extracting(Connection::getProviderAccountId)
                        .containsExactly(completed.providerAccountId());
            }
        }
    }

    @Test
    void shouldKeepGitLabWhenTheFirstGitHubConnectionCompletes() {
        ensureGitHubProvider();
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("gitlab-" + UUID.randomUUID()));
        long installation = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 1) + 1;
        var gitLab = new Connection(
                fresh.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));
        ConnectionFixtures.reachState(gitLab, ConnectionState.ACTIVE);
        connections.saveAndFlush(gitLab);

        callbacks.completeFirstConnection(
                new ConnectAttempt(fresh.getId(), IntegrationKind.GITHUB, clock.instant(), actorAccountId),
                verifiedInstallation(fresh, installation).completed(77L));

        assertThat(connections.findByWorkspaceId(fresh.getId()))
                .extracting(Connection::getKind)
                .containsExactlyInAnyOrder(IntegrationKind.GITLAB, IntegrationKind.GITHUB);
        assertThat(connections
                        .findActive(fresh.getId(), IntegrationKind.GITLAB)
                        .orElseThrow()
                        .getId())
                .isEqualTo(gitLab.getId());
    }

    @Test
    void shouldNotConnectAWorkspaceThatWasRemovedAfterThePersonStarted() {
        var removed = workspaces.save(WorkspaceTestFixtures.activeWorkspace("removed-" + UUID.randomUUID()));
        var attempt = firstAttempt(removed);
        var completed = firstExchange(removed, team);
        fixtureRows.update("UPDATE workspace SET status = 'PURGED' WHERE id = ?", removed.getId());

        assertThatThrownBy(() -> callbacks.completeFirstConnection(attempt, completed))
                .isInstanceOf(EntityNotFoundException.class);

        assertThat(connections.findByWorkspaceId(removed.getId())).isEmpty();
    }

    @Test
    void shouldConnectTheOlderOfTwoDisconnectedInstallationsAgain() {
        ensureGitHubProvider();
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("older-" + UUID.randomUUID()));
        long installation = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 2) + 1;
        Connection older = disconnectedInstallation(fresh, installation);
        Connection newer = disconnectedInstallation(fresh, installation + 1);
        var attempt = new ConnectAttempt(
                fresh.getId(),
                IntegrationKind.GITHUB,
                clock.instant(),
                actorAccountId,
                null,
                older.getLifecycleGeneration() + newer.getLifecycleGeneration());

        Connection active = callbacks.completeFirstConnection(
                attempt, verifiedInstallation(fresh, installation).completed(77L));

        assertThat(active.getId()).isEqualTo(older.getId());
        assertThat(active.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(connections.findById(newer.getId()).orElseThrow().getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    private Connection disconnectedInstallation(Workspace target, long installation) {
        var connection =
                new Connection(target.getId(), IntegrationKind.GITHUB, installationConfig(target, installation));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        return connections.saveAndFlush(connection);
    }

    private static ConnectionConfig installationConfig(Workspace target, long installation) {
        return Objects.requireNonNull(
                verifiedInstallation(target, installation).completed(77L).config());
    }

    /** The app on the GitHub account of the workspace. */
    private static VerifiedInstallation verifiedInstallation(Workspace target, long installation) {
        return new VerifiedInstallation(new InstallationData(
                installation,
                installation,
                target.getAccountLogin(),
                GitHubAccountType.ORGANIZATION,
                null,
                List.of(),
                null));
    }

    /** What the state of an attempt holds when the workspace has never changed a Slack connection. */
    private ConnectAttempt firstAttempt(Workspace target) {
        return new ConnectAttempt(target.getId(), IntegrationKind.SLACK, clock.instant(), actorAccountId);
    }

    private ConnectFinalization.Completed firstExchange(Workspace target, String chosenTeam) {
        var app = register(target);
        String issued = "token-" + UUID.randomUUID();
        when(client.exchangeCode(any(), anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true,
                        null,
                        issued,
                        new SlackOAuthClient.OAuthV2Access.Team(chosenTeam, "Team"),
                        null,
                        null,
                        "U-BOT",
                        app.nativeId()));
        when(client.botIdentity(issued)).thenReturn(new SlackOAuthClient.BotIdentity(true, chosenTeam, "U-BOT", null));
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(
                new ConnectionTarget(IntegrationKind.SLACK, target.getId(), null, app.id()), Map.of("code", "code"));
        return completed;
    }

    @Test
    void shouldNotConnectWhenTheConnectionEndedWhileSlackAnswered() {
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(target(), Map.of("code", "code"));
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            Connection current = connections.findById(owner.getId()).orElseThrow();
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(current);
        });
        assertThatThrownBy(() -> callbacks.completeConnection(owner, completed, actorAccountId))
                .isInstanceOf(IllegalStateException.class);
        verify(client, never()).revokeStrict(anyString(), anyString());
        assertThat(connections.findById(owner.getId()).orElseThrow().getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }
}
