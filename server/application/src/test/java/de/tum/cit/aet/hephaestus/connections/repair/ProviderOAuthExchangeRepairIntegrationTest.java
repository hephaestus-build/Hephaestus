package de.tum.cit.aet.hephaestus.connections.repair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.OAuthExchangeRepair;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.EncryptionContext;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthCallbackService;
import de.tum.cit.aet.hephaestus.connections.oauth.OAuthStateService.StateBinding;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.InstallationData;
import de.tum.cit.aet.hephaestus.mentor.slack.connect.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.mentor.slack.connect.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.mentor.slack.connect.SlackOAuthException;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.Serial;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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

class ProviderOAuthExchangeRepairIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OAuthExchangeRepair exchanges;

    @Autowired
    private ProviderResourceRepairs coordination;

    @Autowired
    private ProviderResourceRepairRepository rows;

    @Autowired
    private ConnectionProviderRepairRepository references;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private SlackOAuthClient client;

    @Autowired
    private OAuthCallbackService callbacks;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ProviderResourceRepairDispatcher dispatcher;

    @Autowired
    private Clock clock;

    private Workspace workspace;
    private Connection owner;
    private String team;
    private String token;
    private Long actorAccountId;
    private final List<UUID> unowned = new ArrayList<>();

    @BeforeEach
    void ownAttempt() {
        String suffix = UUID.randomUUID().toString();
        actorAccountId = Objects.requireNonNull(
                persistInstanceAdmin("exchange-actor-" + suffix).getId());
        team = "T" + suffix.replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        token = "test-bot-token-" + suffix;
        workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("exchange-" + suffix));
        owner = connections.saveAndFlush(new Connection(
                workspace.getId(),
                IntegrationKind.SLACK,
                null,
                new ConnectionConfig.SlackConfig(null, null, null, Set.of())));
        when(client.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true, null, token, new SlackOAuthClient.OAuthV2Access.Team(team, "Team"), null, null, "U-BOT"));
        when(client.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
    }

    @AfterEach
    void removeOnlyOwnAttempts() {
        reset(client);
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            for (var reference : references.findByWorkspaceIdAndConnection_Id(workspace.getId(), owner.getId())) {
                UUID id = reference.getRepair().getId();
                references.delete(reference);
                rows.deleteById(id);
            }
            unowned.stream().filter(rows::existsById).forEach(rows::deleteById);
        });
    }

    private IntegrationRef ref() {
        return new IntegrationRef(IntegrationKind.SLACK, workspace.getId(), owner.getInstanceKey(), owner.getId());
    }

    private UUID attemptId() {
        return references
                .findByWorkspaceIdAndConnection_Id(workspace.getId(), owner.getId())
                .getFirst()
                .getRepair()
                .getId();
    }

    @Test
    void shouldRetainCommittedIntentWhenTheProcessCrashesAtExchangeDispatch() {
        when(client.exchangeCode(anyString(), anyString())).thenAnswer(call -> {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM connection_provider_repair WHERE workspace_id = ? AND connection_id = ?",
                            Long.class,
                            workspace.getId(),
                            owner.getId()))
                    .isEqualTo(1);
            throw new SimulatedCrash();
        });
        assertThatThrownBy(() -> strategy.finalizeConnect(ref(), Map.of("code", "code")))
                .isInstanceOf(SimulatedCrash.class);
        assertThat(rows.findById(attemptId()).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.REGISTERING);
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport_failure", "internal_error", "fatal_error"})
    void shouldKeepExchangeIntentForErrorsThatCanFollowAPartialSuccess(String reason) {
        when(client.exchangeCode(anyString(), anyString())).thenThrow(new SlackOAuthException(reason));
        assertThatThrownBy(() -> strategy.finalizeConnect(ref(), Map.of("code", "code")))
                .isInstanceOf(SlackOAuthException.class);
        assertThat(rows.findById(attemptId()).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid_code", "access_denied", "bad_client_secret"})
    void shouldRetireAnExchangeThatSlackDefinitivelyRefused(String reason) {
        when(client.exchangeCode(anyString(), anyString())).thenThrow(new SlackOAuthException(reason));
        assertThat(strategy.finalizeConnect(ref(), Map.of("code", "code")))
                .isInstanceOf(ConnectFinalization.Failed.class);
        assertThat(references.findByWorkspaceIdAndConnection_Id(workspace.getId(), owner.getId()))
                .isEmpty();
    }

    @Test
    void shouldPersistTheReturnedIdentityBeforeAuthTestCanFailAndFenceTheUncertainOutcome() {
        String fingerprint = ProviderResourceAdapter.slackTokenFingerprint(token);
        when(client.botIdentity(token)).thenAnswer(call -> {
            assertThat(jdbc.queryForObject(
                            "SELECT observed_token_fingerprint FROM provider_resource_repair WHERE id = ?",
                            String.class,
                            attemptId()))
                    .isEqualTo(fingerprint);
            throw new SlackOAuthException("transport_failure");
        });
        assertThatThrownBy(() -> strategy.finalizeConnect(ref(), Map.of("code", "code")))
                .isInstanceOf(SlackOAuthException.class);
        assertThat(rows.findById(attemptId()).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        assertThat(rows.hasUnresolvedSlackExchange(ResourceType.OAUTH_EXCHANGE, team, "U-BOT", fingerprint, null))
                .isTrue();
        assertThatThrownBy(() -> new TransactionTemplate(manager)
                        .executeWithoutResult(status -> coordination.requireAdoptable(
                                new IntegrationRef(IntegrationKind.SLACK, workspace.getId() + 1, team),
                                new ConnectionConfig.SlackConfig(team, "U-BOT", fingerprint, "Team", null, Set.of()),
                                new BearerToken(token, null))))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldDiscardAnExchangeAfterADeterministicDifferentTeamRefusalWithoutFencingThatTeam() {
        owner.bindInstanceKey("T-EXISTING-" + workspace.getId());
        owner.setConfig(new ConnectionConfig.SlackConfig(
                owner.getInstanceKey(), "U-EXISTING", null, "Existing", null, Set.of()));
        ConnectionFixtures.reachState(owner, IntegrationState.ACTIVE);
        owner = connections.saveAndFlush(owner);
        var completed = strategy.finalizeConnect(ref(), Map.of("code", "code"));
        assertThat(completed).isInstanceOf(ConnectFinalization.Completed.class);
        assertThatThrownBy(() ->
                        callbacks.completeConnection(owner, (ConnectFinalization.Completed) completed, actorAccountId))
                .isInstanceOf(IllegalStateException.class);
        assertThat(references.findByWorkspaceIdAndConnection_Id(workspace.getId(), owner.getId()))
                .isEmpty();
        assertThat(rows.hasUnresolvedSlackExchange(
                        ResourceType.OAUTH_EXCHANGE,
                        team,
                        "U-BOT",
                        ProviderResourceAdapter.slackTokenFingerprint(token),
                        null))
                .isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_repair WHERE kind = 'SLACK' AND resource_type = 'BOT_USER' AND parent_id = ?",
                        Long.class,
                        team))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void shouldLetTheLiveTeamHolderReauthorizeAfterAnExchangeWasSuperseded(
            boolean otherWorkspace, boolean legacyMetadata) {
        var heldConfig = new ConnectionConfig.SlackConfig(
                team,
                legacyMetadata ? null : "U-BOT",
                legacyMetadata ? null : ProviderResourceAdapter.slackTokenFingerprint(token),
                "Team",
                null,
                Set.of());
        Workspace heldWorkspace = otherWorkspace
                ? workspaces.save(WorkspaceTestFixtures.activeWorkspace("held-" + UUID.randomUUID()))
                : workspace;
        Connection holder;
        if (otherWorkspace) {
            holder = new Connection(heldWorkspace.getId(), IntegrationKind.SLACK, team, heldConfig);
        } else {
            owner.bindInstanceKey(team);
            holder = owner;
            holder.setConfig(heldConfig);
        }
        ConnectionFixtures.reachState(holder, IntegrationState.ACTIVE);
        holder.setCredentials(new BearerToken(token, null), converter);
        holder = connections.saveAndFlush(holder);
        if (!otherWorkspace) owner = holder;
        var first = (ConnectFinalization.Completed) strategy.finalizeConnect(ref(), Map.of("code", "old"));
        UUID firstId = Objects.requireNonNull(first.exchangeAttemptId());
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            var edited = connections.findById(owner.getId()).orElseThrow();
            edited.setDisplayName("Changed while the provider answered");
            connections.saveAndFlush(edited);
        });
        assertThatThrownBy(() -> callbacks.completeConnection(owner, first, actorAccountId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("superseded");
        assertThat(rows.findById(firstId).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        String replacement = "replacement-" + token;
        when(client.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true,
                        null,
                        replacement,
                        new SlackOAuthClient.OAuthV2Access.Team(team, "Team"),
                        null,
                        null,
                        "U-BOT"));
        when(client.botIdentity(replacement)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        Connection freshHolder = connections.findById(holder.getId()).orElseThrow();
        var holderRef = new IntegrationRef(IntegrationKind.SLACK, heldWorkspace.getId(), team, freshHolder.getId());
        var next = (ConnectFinalization.Completed) strategy.finalizeConnect(holderRef, Map.of("code", "new"));
        Connection active = callbacks.completeConnection(freshHolder, next, actorAccountId);
        assertThat(active.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(((ConnectionConfig.SlackConfig) active.getConfig()).botTokenFingerprint())
                .isEqualTo(ProviderResourceAdapter.slackTokenFingerprint(replacement));
        assertThat(rows.existsById(firstId)).isTrue();
        assertThat(rows.existsById(Objects.requireNonNull(next.exchangeAttemptId())))
                .isFalse();
        verify(client, never()).revokeStrict(anyString());
    }

    @Test
    void shouldMarkAnUnrelatedDatabaseRefusalAsAnUncertainSlackExchange() {
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(ref(), Map.of("code", "code"));
        UUID attempt = Objects.requireNonNull(completed.exchangeAttemptId());
        var invalid = new ConnectFinalization.Completed(
                completed.instanceKey(), completed.credentials(), "x".repeat(300), completed.config(), attempt);
        assertThatThrownBy(() -> callbacks.completeConnection(owner, invalid, actorAccountId))
                .hasStackTraceContaining("value too long for type character varying(256)");
        assertThat(rows.findById(attempt).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        assertThat(connections.findById(owner.getId()).orElseThrow().getState())
                .isEqualTo(IntegrationState.UNINSTALLED);
    }

    @Test
    void shouldRetryTheSameGitHubInstallationAfterALocalAdoptionRollback() {
        long installation = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 1) + 1;
        var config = new ConnectionConfig.GitHubAppConfig(installation, 77L, "org", "https://github.com", Set.of());
        var verified = new VerifiedInstallation(
                new InstallationData(installation, installation, "org", AccountType.ORGANIZATION, null, List.of()),
                RepositorySelection.ALL);
        Connection github =
                connections.saveAndFlush(new Connection(workspace.getId(), IntegrationKind.GITHUB, null, config));
        String key = Long.toString(installation);
        assertThatThrownBy(() -> callbacks.completeConnection(
                        github,
                        new ConnectFinalization.Completed(key, null, "x".repeat(300), config, null, verified),
                        actorAccountId))
                .hasStackTraceContaining("value too long for type character varying(256)");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_repair WHERE kind = 'GITHUB' AND resource_id = ?",
                        Long.class,
                        key))
                .isZero();
        Connection active = callbacks.completeConnection(
                connections.findById(github.getId()).orElseThrow(),
                new ConnectFinalization.Completed(key, null, "GitHub", config, null, verified),
                actorAccountId);
        assertThat(active.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(active.getInstanceKey()).isEqualTo(key);
    }

    @Test
    void shouldRemoveExchangeEvidenceAtomicallyWithSuccessfulLocalAdoption() {
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(ref(), Map.of("code", "code"));
        UUID attempt = Objects.requireNonNull(completed.exchangeAttemptId());
        Connection active = callbacks.completeConnection(owner, completed, actorAccountId);
        assertThat(active.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(rows.existsById(attempt)).isFalse();
        assertThat(references.findByWorkspaceIdAndConnection_Id(workspace.getId(), active.getId()))
                .isEmpty();
    }

    @Test
    void shouldCreateTheFirstConnectionWhenSlackHasConfirmedTheTeam() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("first-" + UUID.randomUUID()));
        var completed = firstExchange(fresh, team);
        UUID attempt = Objects.requireNonNull(completed.exchangeAttemptId());
        assertThat(connections.findByWorkspaceId(fresh.getId())).isEmpty();
        assertThat(rows.existsById(attempt)).isTrue();
        assertThat(references.findByRepair_Id(attempt)).isEmpty();

        Connection active = callbacks.completeFirstConnection(firstAttempt(fresh), completed);

        assertThat(active.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(active.getInstanceKey()).isEqualTo(team);
        assertThat(connections.findByWorkspaceId(fresh.getId()))
                .extracting(Connection::getId)
                .containsExactly(active.getId());
        assertThat(rows.existsById(attempt)).isFalse();
    }

    @Test
    void shouldFinishAFirstConnectionOnTheRowThatAnEarlierVersionLeft() {
        Connection active = callbacks.completeFirstConnection(firstAttempt(workspace), firstExchange(workspace, team));

        assertThat(active.getId()).isEqualTo(owner.getId());
        assertThat(active.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(active.getInstanceKey()).isEqualTo(team);
    }

    @Test
    void shouldKeepTheEvidenceOfAFirstExchangeWhenAnotherConnectionEndedMeanwhile() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("ended-" + UUID.randomUUID()));
        var attempt = firstAttempt(fresh);
        var completed = firstExchange(fresh, team);
        var other = new Connection(
                fresh.getId(),
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "U-BOT", null, "Team", null, Set.of()));
        ConnectionFixtures.reachState(other, IntegrationState.ACTIVE);
        ConnectionFixtures.reachState(other, IntegrationState.UNINSTALLED);
        connections.saveAndFlush(other);

        assertThatThrownBy(() -> callbacks.completeFirstConnection(attempt, completed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("superseded");

        assertThat(connections.findByWorkspaceId(fresh.getId()))
                .extracting(Connection::getState)
                .containsExactly(IntegrationState.UNINSTALLED);
        assertEvidenceStays(completed);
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
                        .extracting(Connection::getInstanceKey)
                        .containsExactly(completed.instanceKey());
            } else {
                assertEvidenceStays(completed);
            }
        }
    }

    @Test
    void shouldRefuseAFirstGitHubConnectionWhenGitLabWasConnectedMeanwhile() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("gitlab-" + UUID.randomUUID()));
        long installation = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 1) + 1;
        var gitLab = new Connection(
                fresh.getId(),
                IntegrationKind.GITLAB,
                "https://gitlab.com",
                new ConnectionConfig.GitLabConfig("https://gitlab.com", 42L, null, Set.of(), null));
        ConnectionFixtures.reachState(gitLab, IntegrationState.ACTIVE);
        connections.saveAndFlush(gitLab);

        assertThatThrownBy(() -> callbacks.completeFirstConnection(
                        new StateBinding(fresh.getId(), IntegrationKind.GITHUB, clock.instant(), actorAccountId),
                        new ConnectFinalization.Completed(
                                Long.toString(installation), null, "GitHub", installationConfig(installation))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The workspace was connected in the meantime.");

        assertThat(connections.findByWorkspaceId(fresh.getId()))
                .extracting(Connection::getKind)
                .containsExactly(IntegrationKind.GITLAB);
    }

    @Test
    void shouldNotFinishAFirstConnectionWithTheExchangeOfAnotherConnection() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("foreign-" + UUID.randomUUID()));
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(ref(), Map.of("code", "code"));

        assertThatThrownBy(() -> callbacks.completeFirstConnection(firstAttempt(fresh), completed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match its exchange attempt");

        assertThat(connections.findByWorkspaceId(fresh.getId())).isEmpty();
        assertEvidenceStays(completed);
    }

    @Test
    void shouldNotConnectAWorkspaceThatWasRemovedAfterThePersonStarted() {
        var removed = workspaces.save(WorkspaceTestFixtures.activeWorkspace("removed-" + UUID.randomUUID()));
        var attempt = firstAttempt(removed);
        var completed = firstExchange(removed, team);
        jdbc.update("UPDATE workspace SET status = 'PURGED' WHERE id = ?", removed.getId());

        assertThatThrownBy(() -> callbacks.completeFirstConnection(attempt, completed))
                .isInstanceOf(IllegalStateException.class);

        assertThat(connections.findByWorkspaceId(removed.getId())).isEmpty();
        assertEvidenceStays(completed);
    }

    @Test
    void shouldConnectTheOlderOfTwoDisconnectedInstallationsAgain() {
        var fresh = workspaces.save(WorkspaceTestFixtures.activeWorkspace("older-" + UUID.randomUUID()));
        long installation = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 2) + 1;
        Connection older = disconnectedInstallation(fresh, installation);
        Connection newer = disconnectedInstallation(fresh, installation + 1);
        var attempt = new StateBinding(
                fresh.getId(),
                IntegrationKind.GITHUB,
                clock.instant(),
                actorAccountId,
                null,
                older.getLifecycleGeneration() + newer.getLifecycleGeneration());

        Connection active = callbacks.completeFirstConnection(
                attempt,
                new ConnectFinalization.Completed(
                        Long.toString(installation), null, "GitHub", installationConfig(installation)));

        assertThat(active.getId()).isEqualTo(older.getId());
        assertThat(active.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(connections.findById(newer.getId()).orElseThrow().getState())
                .isEqualTo(IntegrationState.UNINSTALLED);
    }

    private Connection disconnectedInstallation(Workspace target, long installation) {
        var connection = new Connection(
                target.getId(), IntegrationKind.GITHUB, Long.toString(installation), installationConfig(installation));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        return connections.saveAndFlush(connection);
    }

    private static ConnectionConfig installationConfig(long installation) {
        return new ConnectionConfig.GitHubAppConfig(installation, 77L, "org", "https://github.com", Set.of());
    }

    /** What the state of an attempt holds when the workspace has never changed a Slack connection. */
    private StateBinding firstAttempt(Workspace target) {
        return new StateBinding(target.getId(), IntegrationKind.SLACK, clock.instant(), actorAccountId);
    }

    private ConnectFinalization.Completed firstExchange(Workspace target, String chosenTeam) {
        String issued = "token-" + UUID.randomUUID();
        when(client.exchangeCode(anyString(), anyString()))
                .thenReturn(new SlackOAuthClient.OAuthV2Access(
                        true,
                        null,
                        issued,
                        new SlackOAuthClient.OAuthV2Access.Team(chosenTeam, "Team"),
                        null,
                        null,
                        "U-BOT"));
        when(client.botIdentity(issued)).thenReturn(new SlackOAuthClient.BotIdentity(true, chosenTeam, "U-BOT", null));
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(
                new IntegrationRef(IntegrationKind.SLACK, target.getId(), null), Map.of("code", "code"));
        unowned.add(Objects.requireNonNull(completed.exchangeAttemptId()));
        return completed;
    }

    private void assertEvidenceStays(ConnectFinalization.Completed completed) {
        assertThat(rows.findById(Objects.requireNonNull(completed.exchangeAttemptId()))
                        .orElseThrow()
                        .getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
    }

    @Test
    void shouldKeepAnObservedExchangeWhenItsConnectionIsUninstalledBeforeLocalCompletion() {
        var completed = (ConnectFinalization.Completed) strategy.finalizeConnect(ref(), Map.of("code", "code"));
        UUID attempt = Objects.requireNonNull(completed.exchangeAttemptId());
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            Connection current = connections.findById(owner.getId()).orElseThrow();
            ConnectionFixtures.reachState(current, IntegrationState.UNINSTALLED);
            connections.saveAndFlush(current);
        });
        assertThatThrownBy(() -> callbacks.completeConnection(owner, completed, actorAccountId))
                .isInstanceOf(IllegalStateException.class);
        assertThat(rows.findById(attempt).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        assertThat(rows.hasUnresolvedSlackExchange(
                        ResourceType.OAUTH_EXCHANGE,
                        team,
                        "U-BOT",
                        ProviderResourceAdapter.slackTokenFingerprint(token),
                        null))
                .isTrue();
        verify(client, never()).revokeStrict(anyString());
        assertThat(connections.findById(owner.getId()).orElseThrow().getState())
                .isEqualTo(IntegrationState.UNINSTALLED);
    }

    @Test
    void shouldKeepThePersistedFingerprintAcrossRestartAndCredentialKeyRotation() {
        String fingerprint = ProviderResourceAdapter.slackTokenFingerprint(token);
        UUID attempt = exchanges.begin(ref());
        exchanges.observed(attempt, team, "U-BOT", fingerprint);
        var firstProcess = new CredentialBundleConverter("a".repeat(32));
        owner.setCredentials(new BearerToken(token, null), firstProcess);
        owner = connections.saveAndFlush(owner);
        var restarted = new CredentialBundleConverter("b".repeat(32), 2, "a".repeat(32), 1);
        Connection persisted = connections.findById(owner.getId()).orElseThrow();
        var context = new EncryptionContext(
                workspace.getId(), IntegrationKind.SLACK, null, "connection.credentials_encrypted");
        var decrypted = restarted.decrypt(
                Objects.requireNonNull(persisted.getCredentialsEncrypted()),
                context,
                persisted.getCredentialsKeyVersion());
        assertThat(decrypted)
                .isInstanceOfSatisfying(
                        BearerToken.class,
                        bearer -> assertThat(ProviderResourceAdapter.slackTokenFingerprint(bearer.token()))
                                .isEqualTo(fingerprint));
        persisted.setCredentials(decrypted, restarted);
        connections.saveAndFlush(persisted);
        var secondRestart = new CredentialBundleConverter("b".repeat(32), 2, null, null);
        Connection rotated = connections.findById(owner.getId()).orElseThrow();
        var afterRotation = secondRestart.decrypt(Objects.requireNonNull(rotated.getCredentialsEncrypted()), context);
        assertThat(afterRotation)
                .isInstanceOfSatisfying(
                        BearerToken.class,
                        bearer -> assertThat(ProviderResourceAdapter.slackTokenFingerprint(bearer.token()))
                                .isEqualTo(fingerprint));
        assertThat(jdbc.queryForObject(
                        "SELECT observed_token_fingerprint FROM provider_resource_repair WHERE id = ?",
                        String.class,
                        attempt))
                .isEqualTo(fingerprint);
        assertThat(rotated.getCredentialsKeyVersion()).isEqualTo(2);
    }

    @Test
    void shouldUseTheMatchingTokenWhenTheFirstSurvivingOwnerHasAlreadyRotatedItsCredential() {
        String fingerprint = ProviderResourceAdapter.slackTokenFingerprint(token);
        UUID repairId = Objects.requireNonNull(new TransactionTemplate(manager).execute(status -> {
            owner.bindInstanceKey(team);
            ConnectionFixtures.reachState(owner, IntegrationState.UNINSTALLED);
            owner.setConfig(new ConnectionConfig.SlackConfig(team, "U-BOT", fingerprint, "Team", null, Set.of()));
            owner = connections.saveAndFlush(owner);
            Workspace otherWorkspace =
                    workspaces.save(WorkspaceTestFixtures.activeWorkspace("second-owner-" + UUID.randomUUID()));
            Connection other = new Connection(otherWorkspace.getId(), IntegrationKind.SLACK, team, owner.getConfig());
            ConnectionFixtures.reachState(other, IntegrationState.UNINSTALLED);
            other = connections.saveAndFlush(other);
            var target = new ProviderResourceAdapter.Resource(
                    IntegrationKind.SLACK,
                    "https://slack.com",
                    ResourceType.BOT_TOKEN,
                    team + "/U-BOT",
                    fingerprint,
                    null);
            var row =
                    rows.save(new ProviderResourceRepair(target, clock.instant().minusSeconds(1)));
            references.saveAndFlush(new ConnectionProviderRepair(owner, row));
            references.saveAndFlush(new ConnectionProviderRepair(other, row));
            var ordered = references.findByRepair_Id(row.getId());
            for (int index = 0; index < ordered.size(); index++) {
                Connection connection = ordered.get(index).getConnection();
                String value = index == 0 ? token + "-rotated" : token;
                connection.setConfig(new ConnectionConfig.SlackConfig(
                        team, "U-BOT", ProviderResourceAdapter.slackTokenFingerprint(value), "Team", null, Set.of()));
                connection.setCredentials(new BearerToken(value, null), converter);
            }
            return row.getId();
        }));
        dispatcher.dispatch(repairId);
        verify(client).revokeStrict(token);
        verify(client, never()).botIdentity(token + "-rotated");
        assertThat(rows.existsById(repairId)).isFalse();
    }

    private static final class SimulatedCrash extends Error {
        @Serial
        private static final long serialVersionUID = 1L;
    }
}
