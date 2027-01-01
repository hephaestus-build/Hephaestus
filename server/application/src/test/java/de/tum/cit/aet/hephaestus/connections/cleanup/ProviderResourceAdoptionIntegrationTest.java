package de.tum.cit.aet.hephaestus.connections.cleanup;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.CheckedConnect;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceCleanupServices;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookClient.Subscription;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook.OutlineWebhookUrl;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackOAuthException;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackResourceAdapter;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.IOException;
import java.io.Serial;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientException;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;

/** Real adapter boundaries and PostgreSQL coordination, with deterministic provider transport fakes. */
class ProviderResourceAdoptionIntegrationTest extends BaseIntegrationTest {
    private static final PublicApiUrls URLS =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test")));
    private static final String FAULT_MESSAGE = "a message that can hold a token";

    /** The installation that a restored copy of the database was copied from. */
    private static final PublicApiUrls ORIGINAL =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://original.example.test")));

    @Autowired
    private ReplaceToken replaceToken;

    @Autowired
    private ConnectionAdminService connectionAdmin;

    @Autowired
    private ProviderResourceOperationRepository rows;

    @Autowired
    private ProviderResourceOperationOwnerRepository references;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private ConnectionProblemService problem;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PublicApiUrls publicApiUrls;

    @Autowired
    private GitLabWebhookClient gitLab;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ApplicationContext beans;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final List<UUID> created = new ArrayList<>();

    private long admin() {
        return Objects.requireNonNull(accounts.saveAndFlush(AccountFixtures.instanceAdmin("Connection admin"))
                .getId());
    }

    @AfterEach
    void removeOwnFences() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            for (UUID id : created) {
                references.deleteAll(references.findByOperation_Id(id));
                rows.deleteById(id);
            }
        });
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void anAcceptedLateRemovalCannotDestroyAnAdmittedReplacement(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        List<UUID> pending = request(context, old);
        assertThat(pending).isNotEmpty();
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        if (IntegrationKind.SLACK.equals(kind)) {
            assertThatThrownBy(() -> adopt(context, provider, true, true)).isInstanceOf(ResponseStatusException.class);
        }
        Connection fresh = adopt(context, provider, true, false);
        provider.live.add(provider.freshRemoteKey());
        provider.completeAccepted();
        context.clock().now = context.clock().now.plusSeconds(61);
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(provider.live).containsExactly(provider.freshRemoteKey());
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThat(connections
                        .findByIdAndWorkspaceId(fresh.getId(), fresh.getWorkspaceId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        if (IntegrationKind.SLACK.equals(kind)) {
            assertThat(provider.botActive.get(provider.oldBot())).isFalse();
            assertThat(provider.botActive.get(provider.freshBot())).isTrue();
            assertThat(provider.botMemberships.get(provider.oldBot())).isEmpty();
            assertThat(provider.botMemberships.get(provider.freshBot())).containsExactly("fresh-channel");
        }
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void aLiveOwnerInAnotherWorkspacePreventsRemoval(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        // Slack's replacement token still holds the same bot user. Other adapters share the exact resource.
        Connection holder = owner(
                provider,
                IntegrationKind.SLACK.equals(kind),
                IntegrationKind.SLACK.equals(kind),
                ConnectionState.ACTIVE);
        assertThat(request(context, old)).isEmpty();
        assertThat(provider.accepted).isEmpty();
        assertThat(connections
                        .findByIdAndWorkspaceId(holder.getId(), holder.getWorkspaceId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldRemoveARegistrationThatReturnsAfterUninstall(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        UUID intent = begin(context, provider, owner, provider.freshId);
        provider.live.add(provider.freshRemoteKey());
        context.transactions().executeWithoutResult(status -> {
            Connection current = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        });
        Boolean adopted = context.transactions()
                .execute(status -> context.services()
                        .registrations
                        .completeRegistration(
                                owner.getWorkspaceId(),
                                owner.getId(),
                                intent,
                                provider.hook(provider.freshId),
                                ignored -> provider.holding(owner, provider.freshId)));
        assertThat(adopted).isFalse();
        List<UUID> cleanup = references.findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), owner.getId()).stream()
                .map(ref -> ref.getOperation().getId())
                .toList();
        created.addAll(cleanup);
        assertThat(rows.existsById(intent)).isFalse();
        assertThat(cleanup).isNotEmpty();
        provider.terminal = true;
        cleanup.forEach(context.dispatcher()::dispatch);
        // The late response removes only the webhook that it created.
        assertThat(provider.live).containsExactly(provider.oldRemoteKey());
        assertThat(connections
                        .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldRetireTheOldHookOnlyWhenItsReplacementIsAdopted(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        provider.terminal = true;
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);

        UUID intent = begin(context, provider, owner, provider.freshId);
        assertThat(captured(context, owner)).extracting(Captured::id).containsExactly(intent);
        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        provider.live.add(provider.freshRemoteKey());
        assertThat(complete(context, provider, owner, intent, provider.freshId)).isTrue();

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.freshId));
        List<Captured> removals = captured(context, owner);
        assertThat(removals)
                .extracting(removal -> removal.resource().resourceId())
                .containsExactly(provider.oldRemoteKey());
        removals.forEach(removal -> context.dispatcher().dispatch(removal.id()));
        assertThat(provider.live).containsExactly(provider.freshRemoteKey());
        assertThat(captured(context, owner)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldCloseOnlyTheRegistrationThatCreatedNothing(IntegrationKind kind) {
        for (ConnectionState state : List.of(ConnectionState.ACTIVE, ConnectionState.DISCONNECTED)) {
            Wire provider = new Wire(kind);
            Context context = context(provider);
            Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
            UUID intent = begin(context, provider, owner, provider.freshId);
            if (state != ConnectionState.ACTIVE) {
                context.transactions()
                        .executeWithoutResult(status -> ConnectionFixtures.reachState(current(owner), state));
            }

            // The second call finds the registration closed.
            for (int call = 0; call < 2; call++) {
                context.transactions()
                        .executeWithoutResult(status -> context.services()
                                .registrations
                                .cancelRegistration(owner.getWorkspaceId(), owner.getId(), intent));
            }

            assertThat(rows.existsById(intent)).isFalse();
            assertThat(captured(context, owner)).as(state.name()).isEmpty();
            assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldBeginNoRegistrationForAConnectionThatChangedSinceTheCallerReadIt(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection rekeyed = owner(provider, false, false, ConnectionState.ACTIVE);
        context.transactions()
                .executeWithoutResult(
                        status -> current(rekeyed).setCredentials(new BearerToken("next-key", null), converter));
        Wire other = new Wire(kind);
        Connection disconnected = owner(other, false, false, ConnectionState.ACTIVE);
        context.transactions()
                .executeWithoutResult(
                        status -> ConnectionFixtures.reachState(current(disconnected), ConnectionState.DISCONNECTED));

        assertThatThrownBy(() -> begin(context, provider, rekeyed, provider.freshId))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> begin(context, other, disconnected, other.freshId))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(captured(context, rekeyed)).isEmpty();
        assertThat(captured(context, disconnected)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldRemoveOnlyItsOwnHookWhenASlowerRegistrationReturnsAfterANewerOne(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        long newerId = provider.freshId + 1;
        UUID slower = begin(context, provider, owner, provider.freshId);
        UUID newer = begin(context, provider, owner, newerId);

        assertThat(complete(context, provider, owner, newer, newerId)).isTrue();
        assertThat(complete(context, provider, owner, slower, provider.freshId)).isFalse();

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, newerId));
        assertThat(captured(context, owner))
                .extracting(removal -> removal.resource().resourceId())
                .containsExactlyInAnyOrder(provider.oldRemoteKey(), provider.freshRemoteKey());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldNotAdoptAHookThatWasRequestedBeforeAReconnect(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        UUID intent = begin(context, provider, owner, provider.freshId);
        context.transactions().executeWithoutResult(status -> {
            Connection reconnected = current(owner);
            ConnectionFixtures.reachState(reconnected, ConnectionState.DISCONNECTED);
            ConnectionFixtures.reachState(reconnected, ConnectionState.ACTIVE);
        });

        assertThat(complete(context, provider, owner, intent, provider.freshId)).isFalse();

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        assertThat(captured(context, owner))
                .extracting(removal -> removal.resource().resourceId())
                .containsExactly(provider.freshRemoteKey());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldBeginNoRegistrationWhenAnotherHookWasStoredMeanwhile(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        context.transactions()
                .executeWithoutResult(status -> webhooks.replace(
                        current(owner),
                        provider.holding(owner, provider.oldId),
                        provider.holding(owner, provider.freshId)));

        assertThatThrownBy(() -> begin(context, provider, owner, provider.freshId + 1))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.freshId));
        assertThat(captured(context, owner)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldNotRetireAReplacedHookThatAnotherWorkspaceHolds(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        owner(provider, false, false, ConnectionState.ACTIVE, new BearerToken("other-key", null), true);

        UUID intent = begin(context, provider, owner, provider.freshId);
        assertThat(complete(context, provider, owner, intent, provider.freshId)).isTrue();

        assertThat(captured(context, owner)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldNotAdoptAHookWhileADisconnectCommits(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        UUID intent = begin(context, provider, owner, provider.freshId);
        HeldTransaction disconnect = HeldTransaction.holdIn(context.transactions(), jdbc, () -> {
            Connection leaving = current(owner);
            context.services().registrations.requestRemoval(leaving);
            ConnectionFixtures.reachState(leaving, ConnectionState.DISCONNECTED);
        });

        var completing =
                CompletableFuture.supplyAsync(() -> complete(context, provider, owner, intent, provider.freshId));
        disconnect.commitAfter(completing, () -> assertThat(completing.isDone()).isFalse());

        assertThat(completing.get(20, TimeUnit.SECONDS)).isFalse();
        assertThat(current(owner).getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(captured(context, owner))
                .extracting(removal -> removal.resource().resourceId())
                .containsExactlyInAnyOrder(provider.oldRemoteKey(), provider.freshRemoteKey());
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldSerializeCrossWorkspaceAdoptionBehindCapturedRemoval(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        HeldTransaction capture = HeldTransaction.holdIn(context.transactions(), jdbc, () -> request(context, old));
        var adopting = CompletableFuture.supplyAsync(() -> adopt(context, provider, false, false));
        capture.commitAfter(adopting, () -> assertThat(adopting.isDone()).isFalse());
        assertThatThrownBy(() -> adopting.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
        assertThat(provider.accepted).isEmpty();
    }

    /** The removal names the webhook ID of the ended connection, so it cannot reach one that was created after it. */
    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldKeepTheHookThatANewConnectionRegistersBeforeTheRemovalRuns(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        provider.terminal = true;
        Context context = context(provider);
        List<UUID> pending = request(context, owner(provider, false, false, ConnectionState.DISCONNECTED));
        Connection fresh = ownerWithoutHook(provider);
        UUID intent = begin(context, fresh, WebhookSet.NONE, registration(provider, true));
        provider.live.add(provider.freshRemoteKey());
        assertThat(complete(context, provider, fresh, intent, provider.freshId)).isTrue();
        assertThat(provider.live).containsExactlyInAnyOrder(provider.oldRemoteKey(), provider.freshRemoteKey());

        pending.forEach(context.dispatcher()::dispatch);

        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThat(provider.live).containsExactly(provider.freshRemoteKey());
        assertThat(hooksOf(fresh)).isEqualTo(provider.holding(fresh, provider.freshId));
        assertThat(captured(context, fresh)).isEmpty();
    }

    /** The provider gave the ID of the removed webhook to a new one. */
    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldAdoptNoHookWithTheIdOfAnUnfinishedRemoval(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        request(context, owner(provider, false, false, ConnectionState.DISCONNECTED));
        Connection fresh = ownerWithoutHook(provider);
        UUID intent = begin(context, fresh, WebhookSet.NONE, registration(provider, false));

        assertThatThrownBy(() -> complete(context, provider, fresh, intent, provider.oldId))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(hooksOf(fresh)).isEqualTo(WebhookSet.NONE);
        assertThat(captured(context, fresh)).extracting(Captured::id).containsExactly(intent);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldRemoveNothingWhenDiscoveryMeetsAnAdoptionThatCommits(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = ownerWithoutHook(provider);
        UUID intent = begin(context, owner, WebhookSet.NONE, registration(provider, true));
        HeldTransaction adoption = HeldTransaction.holdIn(
                context.transactions(),
                jdbc,
                () -> assertThat(complete(context, provider, owner, intent, provider.freshId))
                        .isTrue());

        var discovering = CompletableFuture.runAsync(
                () -> context.services().cleanups.recordDiscovered(intent, List.of(provider.hook(provider.freshId))));
        adoption.commitAfter(discovering, () -> assertThat(discovering.isDone()).isFalse());
        discovering.get(20, TimeUnit.SECONDS);

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.freshId));
        assertThat(captured(context, owner)).isEmpty();
        assertThat(rows.findByIdentityHash(provider.hook(provider.freshId).identity()))
                .isEmpty();
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldObserveACrossWorkspaceOwnerThatCommitsBeforeRemoval(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        HeldTransaction adoption =
                HeldTransaction.holdIn(context.transactions(), jdbc, () -> adopt(context, provider, false, false));
        var capture = CompletableFuture.supplyAsync(() -> request(context, old));
        adoption.commitAfter(capture, () -> assertThat(capture.isDone()).isFalse());
        assertThat(capture.get(20, TimeUnit.SECONDS)).isEmpty();
        assertThat(provider.accepted).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldLeaveAHookAtAnotherPublicAddressAfterADisconnect(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        provider.receiver = ORIGINAL;
        provider.terminal = true;
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.DISCONNECTED);

        List<UUID> pending = request(context, owner);
        pending.forEach(context.dispatcher()::dispatch);

        assertThat(provider.accepted).isEmpty();
        assertThat(provider.live).containsExactly(provider.oldRemoteKey());
        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        assertThat(pending)
                .singleElement()
                .satisfies(id -> assertThat(rows.findById(id).orElseThrow().getState())
                        .isEqualTo(ProviderResourceOperationState.CONFIRMATION_REQUIRED));
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldRetainEveryFenceWhenTheProviderHidesItsTargetBehind404(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        List<UUID> pending = request(context, old);
        provider.readUnavailable = true;
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(pending).allMatch(rows::existsById);
        assertThat(provider.accepted).isEmpty();
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        assertThat(adopt(context, provider, true, false).getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldResumeEachAdapterAfterACrashBeforeDispatchWithoutLosingItsFence(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        List<UUID> pending = request(context, owner(provider, false, false, ConnectionState.DISCONNECTED));
        provider.crashBeforeRead = true;
        assertThatThrownBy(() -> pending.forEach(context.dispatcher()::dispatch))
                .isInstanceOf(SimulatedCrash.class);
        assertThat(provider.accepted).isEmpty();
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        adopt(context, provider, true, false);
        provider.live.add(provider.freshRemoteKey());
        context.clock().now = context.clock().now.plusSeconds(601);
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        provider.completeAccepted();
        assertThat(provider.live).containsExactly(provider.freshRemoteKey());
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldRetainEachAdaptersFenceAfterACrashFollowingRemoteDispatch(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        List<UUID> pending = request(context, owner(provider, false, false, ConnectionState.DISCONNECTED));
        provider.crashAfterAccept = true;
        assertThatThrownBy(() -> pending.forEach(context.dispatcher()::dispatch))
                .isInstanceOf(SimulatedCrash.class);
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        adopt(context, provider, true, false);
        provider.live.add(provider.freshRemoteKey());
        provider.completeAccepted();
        context.clock().now = context.clock().now.plusSeconds(601);
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThat(provider.live).containsExactly(provider.freshRemoteKey());
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldRefuseTheIdentityOfARemovalThatNoOperationCapturedYet(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        requestTeardown(old, true);
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        assertThat(provider.accepted).isEmpty();
        assertThat(adopt(context, provider, true, false).getState()).isEqualTo(ConnectionState.ACTIVE);
        requestTeardown(old, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB"})
    void shouldWaitForTheResourceIdentityBeforeLockingTheConnectionForReconnect(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        HeldTransaction identity = HeldTransaction.holdIn(
                context.transactions(),
                jdbc,
                () -> context.services()
                        .operations
                        .coordinate(context.services().resources.held(old)));
        long admin = admin();
        var reconnect = CompletableFuture.supplyAsync(() -> connectionAdmin.createInlineConnection(
                old.getWorkspaceId(),
                IntegrationKind.GITLAB,
                provider.inline(old, "fresh-credential-" + old.getId()),
                admin));
        identity.commitAfter(
                reconnect,
                () -> new TransactionTemplate(manager)
                        .executeWithoutResult(status -> assertThat(fixtureRows.queryForObject(
                                        "SELECT id FROM connection WHERE workspace_id = ? AND id = ? FOR UPDATE NOWAIT",
                                        Long.class,
                                        old.getWorkspaceId(),
                                        old.getId()))
                                .isEqualTo(old.getId())));
        assertThat(reconnect.get(20, TimeUnit.SECONDS).connection().getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    /** Only the old address and its key can end the attempt, so a new address must wait for it. */
    @Test
    void shouldRefuseANewAddressWhenAnAttemptAtTheOldOneBeginsWhileTheReconnectWaits() throws Exception {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        UUID removal = request(context, old).getFirst();
        // An earlier attempt ended without an answer, so a new address is free until the next attempt begins.
        fixtureRows.update(
                "UPDATE provider_resource_operation SET state='AWAITING_CONFIRMATION', attempt_epoch=1, removal_attempts=1, next_attempt_at=clock_timestamp()+interval '1 hour' WHERE id=?",
                removal);
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        HeldTransaction claim = HeldTransaction.holdIn(context.transactions(), jdbc, () -> {
            var operation = rows.findById(removal).orElseThrow();
            context.services().operations.coordinate(List.of(operation.resource()));
            operation.transition(
                    ProviderResourceOperationState.CHECKING, context.clock().instant());
            rows.saveAndFlush(operation);
        });
        long admin = admin();
        var moved = new CheckedConnect.Install(
                new BearerToken("moved-credential-" + old.getId(), null),
                new OutlineConfig("https://moved.example.test", old.getProviderAccountId()));

        var reconnect = CompletableFuture.supplyAsync(() ->
                connectionAdmin.createInlineConnection(old.getWorkspaceId(), IntegrationKind.OUTLINE, moved, admin));
        claim.commitAfter(reconnect, () -> assertThat(reconnect.isDone()).isFalse());

        assertThatThrownBy(() -> reconnect.get(20, TimeUnit.SECONDS))
                .hasCauseInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("still removing its webhook from the previous Outline address");
        assertThat(current(old).getConfig()).isEqualTo(old.getConfig());
        assertThat(state(removal)).isEqualTo(ProviderResourceOperationState.CHECKING);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldResolveAuthenticatedAppAbsenceOnlyBeforeAnyPossibleDispatch(boolean previouslyDispatched) {
        Wire provider = new Wire(IntegrationKind.GITHUB);
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        UUID id = request(context, old).getFirst();
        if (previouslyDispatched) {
            context.dispatcher().dispatch(id);
            assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
            context.clock().now = context.clock().now.plusSeconds(61);
        }
        provider.live.remove(provider.oldRemoteKey());
        context.dispatcher().dispatch(id);
        if (previouslyDispatched) {
            assertThat(rows.findById(id).orElseThrow().getState())
                    .isEqualTo(ProviderResourceOperationState.CONFIRMATION_REQUIRED);
        } else {
            assertThat(rows.existsById(id)).isFalse();
            assertThat(provider.accepted).isEmpty();
        }
    }

    @Test
    void shouldRetryOnlyTheConnectionWhoseAuthorizationWasRestoredWithoutWaitingForBackoff() {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        provider.terminal = true;
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        UUID id = request(context, old).getFirst();
        Wire unrelated = new Wire(IntegrationKind.OUTLINE);
        UUID other = request(context, owner(unrelated, false, false, ConnectionState.DISCONNECTED))
                .getFirst();
        context.transactions().executeWithoutResult(status -> {
            for (UUID rowId : List.of(id, other)) {
                var row = rows.findById(rowId).orElseThrow();
                for (int i = 0; i < 7; i++) {
                    row.transition(
                            ProviderResourceOperationState.CHECKING,
                            context.clock().instant());
                    row.transition(
                            ProviderResourceOperationState.NEEDS_AUTHORIZATION,
                            context.clock().instant());
                }
            }
        });
        Instant delayed = rows.findById(other).orElseThrow().getNextAttemptAt();
        context.dispatcher().dispatch(id);
        assertThat(provider.accepted).isEmpty();
        context.transactions()
                .executeWithoutResult(status -> rows.findById(id)
                        .orElseThrow()
                        .transition(
                                ProviderResourceOperationState.CHECKING,
                                context.clock().instant()));
        assertThatThrownBy(() ->
                        context.services().operations.retryWithRestoredAuthorization(old.getWorkspaceId(), old.getId()))
                .isInstanceOf(TransientDataAccessResourceException.class);
        assertThat(provider.accepted).isEmpty();
        context.transactions()
                .executeWithoutResult(status -> rows.findById(id)
                        .orElseThrow()
                        .transition(
                                ProviderResourceOperationState.NEEDS_AUTHORIZATION,
                                context.clock().instant()));
        context.services().operations.retryWithRestoredAuthorization(old.getWorkspaceId(), old.getId());
        context.dispatcher().dispatch(id);
        assertThat(rows.existsById(id)).isFalse();
        assertThat(provider.live).doesNotContain(provider.oldRemoteKey());
        assertThat(rows.findById(other).orElseThrow().getNextAttemptAt()).isEqualTo(delayed);
        assertThat(rows.findById(other).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.NEEDS_AUTHORIZATION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "OUTLINE"})
    void shouldWakeRemovalThroughAnActualInlineReconnect(IntegrationKind kind) {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection old = Objects.requireNonNull(context.transactions().execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("inline-wake-" + UUID.randomUUID()));
            var owner = new Connection(workspace.getId(), kind, provider.config(false, false));
            ConnectionFixtures.reachState(owner, ConnectionState.DISCONNECTED);
            owner.setCredentials(provider.credential(false), converter);
            return hold(connections.saveAndFlush(owner), provider, provider.oldId);
        }));
        UUID id = request(context, old).getFirst();
        fixtureRows.update(
                "UPDATE provider_resource_operation SET state='NEEDS_AUTHORIZATION', next_attempt_at=clock_timestamp()+interval '1 hour' WHERE id=?",
                id);
        long before = rows.findById(id).orElseThrow().getAttemptEpoch();
        long generation = old.getCredentialsGeneration();
        long lifecycle = old.getLifecycleGeneration();

        var result = connectionAdmin.createInlineConnection(
                old.getWorkspaceId(), kind, provider.inline(old, "restored-" + UUID.randomUUID()), admin());
        Connection reconnected = result.connection();

        assertThat(result.created()).isFalse();
        assertThat(reconnected.getId()).isEqualTo(old.getId());
        assertThat(reconnected.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(reconnected.getLifecycleGeneration()).isEqualTo(lifecycle + 1);
        assertThat(reconnected.getCredentialsGeneration()).isGreaterThan(generation);
        // No manual event or listener call: the real reconnect transaction publishes the durable wake.
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(rows.findById(id)
                                .map(row -> row.getAttemptEpoch() > before)
                                .orElse(true))
                        .isTrue());
    }

    @Test
    void shouldKeepTheGroupHookAdoptableWhenAnAdminReplacesARefusedGitLabToken() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
        Wire provider = new Wire(IntegrationKind.GITLAB);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        long workspace = owner.getWorkspaceId();
        // The new token starts a check of the webhook, and GitLab still has it.
        when(gitLab.getGroupWebhook(workspace, owner.getId(), 99L, provider.oldId))
                .thenReturn(Optional.of(new WebhookInfo(provider.oldId, provider.hookUrl(false))));
        problem.observeCredential(IntegrationKind.GITLAB, workspace, provider.oldRemoteKey(), true);
        assertThat(ConnectionFixtures.problemsOf(current(owner)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);

        var refused = current(owner);
        assertThat(replaceToken.replace(
                        workspace,
                        new BearerToken("fresh-" + UUID.randomUUID(), null),
                        refused.fencingToken(),
                        Cause.credentialReplaced(owner.getId(), null)))
                .isPresent();

        Connection replaced = current(owner);
        assertThat(replaced.getState()).isEqualTo(ConnectionState.ACTIVE);
        // The webhook of this test posts to another address than the server's, and the connection says so.
        assertThat(ConnectionFixtures.problemsOf(replaced)).doesNotContain(ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        assertThat(references.findByWorkspaceIdAndConnectionId(workspace, owner.getId()))
                .isEmpty();

        context.transactions()
                .executeWithoutResult(status -> context.services()
                        .adoption
                        .requireAdoptableChange(
                                current(owner), current(owner).getConfig(), new BearerToken("next", null)));
        context.transactions()
                .executeWithoutResult(status ->
                        context.services().adoption.requireAdoptableHooks(List.of(provider.hook(provider.oldId))));
    }

    @Test
    void shouldWakeRemovalEvenWhileRegistrationDiscoveryKeepsFailing() {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        provider.terminal = true;
        Context context = context(provider);
        Connection old = owner(provider, false, false, ConnectionState.DISCONNECTED);
        UUID id = request(context, old).getFirst();
        UUID registration = Objects.requireNonNull(context.transactions().execute(status -> {
            var marker = new ProviderResource(
                    IntegrationKind.OUTLINE,
                    provider.origin(),
                    ProviderResource.ResourceType.REGISTRATION,
                    "subscriptions",
                    UUID.randomUUID().toString(),
                    ProviderResource.fingerprint(provider.hookUrl(false)));
            var row = rows.saveAndFlush(
                    new ProviderResourceOperation(marker, context.clock().instant()));
            references.save(new ProviderResourceOperationOwner(ProviderResourceCleanupServices.requesting(old), row));
            return row.getId();
        }));
        context.clock().now = context.clock()
                .instant()
                .plus(ProviderResourceOperation.REGISTRATION_OPEN)
                .plusSeconds(1);
        provider.readUnavailable = true;
        context.dispatcher().dispatch(registration);
        assertThat(rows.findById(registration).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);
        provider.readUnavailable = false;
        context.transactions().executeWithoutResult(status -> {
            var removal = rows.findById(id).orElseThrow();
            removal.transition(
                    ProviderResourceOperationState.CHECKING, context.clock().instant());
            removal.transition(
                    ProviderResourceOperationState.NEEDS_AUTHORIZATION,
                    context.clock().instant());
        });

        context.services().operations.retryWithRestoredAuthorization(old.getWorkspaceId(), old.getId());
        context.dispatcher().dispatch(id);

        assertThat(rows.existsById(id)).isFalse();
        assertThat(rows.findById(registration).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldTryARemovalAgainAfterAFaultOfHephaestusBeforeItsRequest(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        List<UUID> pending = request(context, owner(provider, false, false, ConnectionState.DISCONNECTED));
        provider.faultBeforeRead = true;

        try (LogCapture log = new LogCapture(ProviderResourceCleanupDispatcher.class)) {
            pending.forEach(context.dispatcher()::dispatch);

            assertThat(log.events("integration.provider_resource_cleanup.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("error.type", IllegalStateException.class.getName())
                            .containsEntry("integration.kind", kind.name())
                            .extractingByKey("provider_resource_cleanup.id")
                            .isIn(pending.stream().map(UUID::toString).toList()))
                    .asString()
                    .doesNotContain(FAULT_MESSAGE);
            assertThat(log.messagesAtLeast(Level.TRACE)).noneMatch(message -> message.contains(FAULT_MESSAGE));
        }

        assertThat(provider.accepted).isEmpty();
        assertThat(attempts(context, kind, "internal_error")).isEqualTo(1);
        // Slack's bot user stays for an admin: Hephaestus never removes it.
        assertThat(pending)
                .filteredOn(id -> state(id) != ProviderResourceOperationState.CONFIRMATION_REQUIRED)
                .singleElement()
                .satisfies(id -> {
                    var row = rows.findById(id).orElseThrow();
                    assertThat(row.getState()).isEqualTo(ProviderResourceOperationState.PENDING);
                    assertThat(row.getRemovalAttempts()).isZero();
                    assertThat(row.getNextAttemptAt())
                            .isEqualTo(context.clock().instant().plusSeconds(60));
                });

        provider.faultBeforeRead = false;
        context.clock().now = context.clock().now.plusSeconds(61);
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.connections.TestTool#withInstallations")
    void shouldKeepTheOutcomeOpenAfterAFaultOfHephaestusThatFollowsTheRequest(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        List<UUID> pending = request(context, owner(provider, false, false, ConnectionState.DISCONNECTED));
        provider.faultAfterAccept = true;

        pending.forEach(context.dispatcher()::dispatch);

        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThat(attempts(context, kind, "internal_error")).isEqualTo(1);
        assertThat(pending)
                .filteredOn(id -> state(id) != ProviderResourceOperationState.CONFIRMATION_REQUIRED)
                .singleElement()
                .satisfies(id -> assertThat(state(id)).isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION));
    }

    @ParameterizedTest
    @CsvSource({"GITLAB,false", "GITLAB,true", "OUTLINE,false", "OUTLINE,true"})
    void shouldDiscoverARegistrationOnlyAfterANewCredentialReplacesAMissingOrRefusedOne(
            IntegrationKind kind, boolean refused) {
        Wire provider = new Wire(kind);
        Context context = context(provider);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        UUID registration = begin(context, provider, owner, provider.freshId);
        provider.live.add(provider.freshRemoteKey());
        provider.refused = refused;
        context.transactions().executeWithoutResult(status -> {
            Connection leaving = current(owner);
            ConnectionFixtures.reachState(leaving, ConnectionState.DISCONNECTED);
            if (!refused) leaving.setCredentials(null, converter);
        });
        context.clock().now = context.clock()
                .instant()
                .plus(ProviderResourceOperation.REGISTRATION_OPEN)
                .plusSeconds(1);

        context.dispatcher().dispatch(registration);

        assertThat(state(registration)).isEqualTo(ProviderResourceOperationState.NEEDS_AUTHORIZATION);
        assertThat(attempts(context, kind, "needs_authorization")).isEqualTo(1);

        provider.refused = false;
        context.transactions()
                .executeWithoutResult(
                        status -> current(owner).setCredentials(new BearerToken("next-key", null), converter));
        context.services().operations.retryWithRestoredAuthorization(owner.getWorkspaceId(), owner.getId());
        context.dispatcher().dispatch(registration);

        // Discovery ran without a wait for the backoff.
        assertThat(state(registration)).isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);
        assertThat(rows.findById(registration).orElseThrow().getAttemptEpoch()).isEqualTo(2);
    }

    @Test
    void shouldAskForAuthorizationWhenNoAdapterCanDiscoverTheRegistration() {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        Connection owner = owner(provider, false, false, ConnectionState.ACTIVE);
        UUID registration = begin(context(provider), provider, owner, provider.freshId);
        Context other = context(new Wire(IntegrationKind.GITLAB));
        other.clock().now = other.clock()
                .instant()
                .plus(ProviderResourceOperation.REGISTRATION_OPEN)
                .plusSeconds(1);

        other.dispatcher().dispatch(registration);

        assertThat(state(registration)).isEqualTo(ProviderResourceOperationState.NEEDS_AUTHORIZATION);
        assertThat(attempts(other, IntegrationKind.OUTLINE, "needs_authorization"))
                .isEqualTo(1);
    }

    private ProviderResourceOperationState state(UUID operation) {
        return rows.findById(operation).orElseThrow().getState();
    }

    private static double attempts(Context context, IntegrationKind kind, String outcome) {
        return context.metrics()
                .get(ProviderResourceCleanupMetricNames.ATTEMPTS)
                .tags("kind", kind.name().toLowerCase(Locale.ROOT), "outcome", outcome)
                .counter()
                .count();
    }

    /** Stores the request that a disconnect of an earlier release left without a removal row. */
    private void requestTeardown(Connection connection, boolean requested) {
        fixtureRows.update(
                "UPDATE connection SET provider_resource_cleanup_requested_at = CASE WHEN ? THEN now() END"
                        + " WHERE workspace_id = ? AND id = ?",
                requested,
                connection.getWorkspaceId(),
                connection.getId());
    }

    /** Records the intent to create the webhook {@code id}, for the connection as {@code owner} and its old webhook were read. */
    private UUID begin(Context context, Wire provider, Connection owner, long id) {
        return begin(
                context, owner, provider.holding(owner, provider.oldId), registration(provider, id != provider.oldId));
    }

    private UUID begin(Context context, Connection owner, WebhookSet read, ProviderResource registration) {
        UUID intent = Objects.requireNonNull(context.transactions()
                .execute(status -> context.services()
                        .registrations
                        .beginRegistration(
                                owner.getWorkspaceId(),
                                owner.getId(),
                                owner.getLifecycleGeneration(),
                                owner.getCredentialsGeneration(),
                                read,
                                registration)));
        created.add(intent);
        return intent;
    }

    private static ProviderResource registration(Wire provider, boolean fresh) {
        return new ProviderResource(
                provider.kind,
                provider.origin(),
                ProviderResource.ResourceType.REGISTRATION,
                IntegrationKind.GITLAB.equals(provider.kind) ? "99" : "",
                UUID.randomUUID().toString(),
                ProviderResource.fingerprint(provider.hookUrl(fresh)));
    }

    private boolean complete(Context context, Wire provider, Connection owner, UUID intent, long id) {
        return Boolean.TRUE.equals(context.transactions()
                .execute(status -> context.services()
                        .registrations
                        .completeRegistration(
                                owner.getWorkspaceId(),
                                owner.getId(),
                                intent,
                                provider.hook(id),
                                ignored -> provider.holding(owner, id))));
    }

    /** What the connection leaves to remove, read inside a transaction: the removal behind a reference is lazy. */
    private record Captured(UUID id, ProviderResource resource) {}

    private List<Captured> captured(Context context, Connection owner) {
        List<Captured> found = Objects.requireNonNull(context.transactions()
                .execute(status ->
                        references.findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), owner.getId()).stream()
                                .map(ProviderResourceOperationOwner::getOperation)
                                .map(operation -> new Captured(operation.getId(), operation.resource()))
                                .toList()));
        found.forEach(operation -> created.add(operation.id()));
        return found;
    }

    private WebhookSet hooksOf(Connection connection) {
        return webhooks.find(connection.getWorkspaceId(), connection.getId());
    }

    /** Stores the webhook {@code id} for a new connection, in the caller's transaction. */
    private Connection hold(Connection connection, Wire provider, long id) {
        if (connection.getConfig().holdsHooks())
            webhooks.replace(connection, WebhookSet.NONE, provider.holding(connection, id));
        return connection;
    }

    private Connection current(Connection connection) {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), connection.getWorkspaceId())
                .orElseThrow();
    }

    private List<UUID> request(Context context, Connection owner) {
        List<UUID> ids = context.transactions().execute(status -> {
            Connection current = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                    .orElseThrow();
            context.services().registrations.requestRemoval(current);
            return references.findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), owner.getId()).stream()
                    .map(reference -> reference.getOperation().getId())
                    .toList();
        });
        created.addAll(Objects.requireNonNull(ids));
        return ids;
    }

    private Connection adopt(Context context, Wire provider, boolean fresh, boolean sameBot) {
        return Objects.requireNonNull(context.transactions().execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                    "adopt-" + UUID.randomUUID().toString().substring(0, 8)));
            ConnectionConfig config = provider.config(fresh, sameBot);
            CredentialBundle credential = provider.credential(fresh);
            context.services()
                    .adoption
                    .requireAdoptable(new ConnectionTarget(provider.kind, workspace.getId(), null), config, credential);
            long hook = fresh ? provider.freshId : provider.oldId;
            if (config.holdsHooks()) {
                List<ProviderResource> adopted = List.of(provider.hook(hook));
                context.services().operations.coordinate(adopted);
                context.services().adoption.requireAdoptableHooks(adopted);
            }
            Connection connection = new Connection(workspace.getId(), provider.kind, config);

            connection.setCredentials(credential, converter);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            return hold(connections.saveAndFlush(connection), provider, hook);
        }));
    }

    private Connection owner(Wire provider, boolean fresh, boolean sameBot, ConnectionState state) {
        return owner(provider, fresh, sameBot, state, provider.credential(fresh), true);
    }

    private Connection ownerWithoutHook(Wire provider) {
        return owner(provider, true, false, ConnectionState.ACTIVE, provider.credential(true), false);
    }

    private Connection owner(
            Wire provider,
            boolean fresh,
            boolean sameBot,
            ConnectionState state,
            CredentialBundle credential,
            boolean holdsItsHook) {
        return Objects.requireNonNull(new TransactionTemplate(manager).execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                    "operation-owner-" + UUID.randomUUID().toString().substring(0, 8)));
            Connection connection = new Connection(workspace.getId(), provider.kind, provider.config(fresh, sameBot));
            connection.setCredentials(credential, converter);
            ConnectionFixtures.reachState(connection, state);
            connection = connections.saveAndFlush(connection);
            return holdsItsHook ? hold(connection, provider, fresh ? provider.freshId : provider.oldId) : connection;
        }));
    }

    private Context context(Wire provider) {
        var clock = new TestClock();
        var metrics = new SimpleMeterRegistry();
        var services = new ProviderResourceCleanupServices(
                beans, Objects.requireNonNull(entities), URLS, provider::adapter, changesWhen(() -> true), clock);
        return new Context(
                services,
                services.dispatcher(changesWhen(() -> true), metrics),
                new TransactionTemplate(manager),
                clock,
                metrics);
    }

    private record Context(
            ProviderResourceCleanupServices services,
            ProviderResourceCleanupDispatcher dispatcher,
            TransactionTemplate transactions,
            TestClock clock,
            MeterRegistry metrics) {}

    private static final class Wire {
        final IntegrationKind kind;
        final long oldId = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 3) + 1;
        final long freshId = oldId + 1;
        final String oldRoute = UUID.randomUUID().toString();
        final String freshRoute = UUID.randomUUID().toString();
        final Map<Holding, WebhookSet> holdings = new ConcurrentHashMap<>();
        final Set<String> live = ConcurrentHashMap.newKeySet();
        final List<String> accepted = new CopyOnWriteArrayList<>();
        final Map<String, Set<String>> botMemberships = new ConcurrentHashMap<>();
        final Map<String, Boolean> botActive = new ConcurrentHashMap<>();
        PublicApiUrls receiver = URLS;
        boolean terminal;
        boolean crashBeforeRead;
        boolean crashAfterAccept;
        boolean readUnavailable;
        boolean deleteUnavailable;
        boolean refused;
        boolean faultBeforeRead;
        boolean faultAfterAccept;

        Wire(IntegrationKind kind) {
            this.kind = kind;
            live.add(oldRemoteKey());
            botActive.put(oldBot(), true);
            botActive.put(freshBot(), true);
            botMemberships.put(oldBot(), ConcurrentHashMap.newKeySet());
            botMemberships.get(oldBot()).add("old-channel");
            botMemberships.put(freshBot(), ConcurrentHashMap.newKeySet());
            botMemberships.get(freshBot()).add("fresh-channel");
        }

        ProviderResourceAdapter adapter(ConnectionResources resources) {
            return switch (kind.name()) {
                case "FIGMA" -> throw new IllegalArgumentException("Figma has no provider installation");
                case "GITHUB" -> github();
                case "GITLAB" -> gitlab(resources);
                case "SLACK" -> slack(resources);
                case "OUTLINE" -> outline(resources);
                default -> throw new IllegalArgumentException("No fixture for " + kind);
            };
        }

        String oldRemoteKey() {
            return IntegrationKind.SLACK.equals(kind) ? "old-token-" + oldId : Long.toString(oldId);
        }

        String freshRemoteKey() {
            return IntegrationKind.SLACK.equals(kind) ? "fresh-token-" + oldId : Long.toString(freshId);
        }

        String oldBot() {
            return "U" + oldId;
        }

        String freshBot() {
            return "U" + freshId;
        }

        String team() {
            return "T" + oldId;
        }

        String origin() {
            return switch (kind.name()) {
                case "FIGMA" -> throw new IllegalArgumentException("Figma has no provider installation");
                case "GITHUB" -> "https://github.com";
                case "GITLAB" -> "https://gitlab.example.test";
                case "SLACK" -> "https://slack.com";
                case "OUTLINE" -> "https://outline.example.test";
                default -> throw new IllegalArgumentException("No fixture for " + kind);
            };
        }

        String providerAccountId(boolean fresh) {
            return IntegrationKind.SLACK.equals(kind) ? team() : Long.toString(fresh ? freshId : oldId);
        }

        String hookUrl(boolean fresh) {
            return OutlineWebhookUrl.of(receiver, "key/" + (fresh ? freshRoute : oldRoute))
                    .value();
        }

        CredentialBundle credential(boolean fresh) {
            return new BearerToken(fresh ? freshRemoteKey() : oldRemoteKey(), null);
        }

        CheckedConnect inline(Connection previous, String token) {
            var credential = new BearerToken(token, null);
            return switch (previous.getKind().name()) {
                case "GITLAB" ->
                    new CheckedConnect.ReconnectSource(
                            credential,
                            previous.getId(),
                            new TokenCheck.Account("group", AccountType.ORG),
                            previous.getConfig());
                case "OUTLINE" ->
                    new CheckedConnect.Install(
                            credential, new OutlineConfig(origin(), previous.getProviderAccountId()));
                default -> throw new IllegalArgumentException("Expected an inline connection");
            };
        }

        ConnectionConfig config(boolean fresh, boolean sameBot) {
            long id = fresh ? freshId : oldId;
            return switch (kind.name()) {
                case "FIGMA" -> throw new IllegalArgumentException("Figma has no provider installation");
                case "GITHUB" -> new GitHubAppConfig(id, 77L, origin());
                case "GITLAB" -> new GitLabConfig(origin(), 99L, null);
                case "SLACK" ->
                    new SlackConfig(
                            team(),
                            fresh && !sameBot ? freshBot() : oldBot(),
                            SlackHeldResources.tokenFingerprint(fresh ? freshRemoteKey() : oldRemoteKey()),
                            "Team",
                            null);
                case "OUTLINE" -> new OutlineConfig(origin(), providerAccountId(fresh));
                default -> throw new IllegalArgumentException("No fixture for " + kind);
            };
        }

        private record Holding(long connectionId, long hookId) {}

        /**
         * The webhooks of {@code owner} after it adopted the webhook {@code id}. Each call for the same connection answers the
         * same set. Another connection holds the same webhook in a registration of its own.
         */
        WebhookSet holding(Connection owner, long id) {
            return holdings.computeIfAbsent(new Holding(Objects.requireNonNull(owner.getId()), id), ignored -> {
                boolean fresh = id != oldId;
                String ownership = ProviderResource.fingerprint(hookUrl(fresh));
                if (IntegrationKind.GITLAB.equals(kind)) return ConnectionWebhookFixtures.groupHook(id, ownership);
                WebhookSet set = ConnectionWebhookFixtures.subscription(
                        Long.toString(id), "key/" + (fresh ? freshRoute : oldRoute));
                // Without a recorded URL, the route stands for the URL at this server.
                return receiver == URLS
                        ? set
                        : set.withOwnership(set.single().orElseThrow().id(), ownership);
            });
        }

        /** The webhook {@code id}, as its registration requested it. */
        ProviderResource hook(long id) {
            return new ProviderResource(
                    kind,
                    origin(),
                    IntegrationKind.GITLAB.equals(kind)
                            ? ProviderResource.ResourceType.GROUP_HOOK
                            : ProviderResource.ResourceType.SUBSCRIPTION,
                    IntegrationKind.GITLAB.equals(kind) ? "99" : "",
                    Long.toString(id),
                    ProviderResource.fingerprint(hookUrl(id != oldId)));
        }

        void completeAccepted() {
            for (String key : accepted) live.remove(key);
            if (IntegrationKind.SLACK.equals(kind)) {
                Objects.requireNonNull(botMemberships.get(oldBot())).clear();
                botActive.put(oldBot(), false);
            }
        }

        private void accept(String key) {
            accepted.add(key);
            if (crashAfterAccept) {
                crashAfterAccept = false;
                throw new SimulatedCrash();
            }
            if (faultAfterAccept) throw fault();
            if (terminal) {
                live.remove(key);
                return;
            }
            throw unanswered();
        }

        private void inspect() {
            if (crashBeforeRead) {
                crashBeforeRead = false;
                throw new SimulatedCrash();
            }
            if (faultBeforeRead) throw fault();
            if (refused) throw answered(401);
            // GitHub answers 404 for an installation only when it is gone, and 403 when it hides one.
            if (readUnavailable) throw answered(IntegrationKind.GITHUB.equals(kind) ? 403 : 404);
        }

        /** What the client of this provider makes of an answer with an error status. */
        private RuntimeException answered(int status) {
            return thrownByClient(
                    WebClientResponseException.create(status, "answer", HttpHeaders.EMPTY, new byte[0], null));
        }

        /** What the client of this provider makes of a request that got no answer. */
        private RuntimeException unanswered() {
            return thrownByClient(new WebClientRequestException(
                    new IOException("connection lost before provider acknowledgement"),
                    HttpMethod.DELETE,
                    URI.create(origin()),
                    HttpHeaders.EMPTY));
        }

        private RuntimeException thrownByClient(WebClientException failure) {
            return switch (kind.name()) {
                case "FIGMA" -> throw new IllegalArgumentException("Figma has no provider installation");
                case "GITHUB" -> new UncheckedIOException(new IOException("GitHub error", failure));
                case "GITLAB" -> failure;
                case "SLACK" -> new SlackOAuthException("internal_error", failure);
                case "OUTLINE" -> new OutlineApiException("Outline error", failure);
                default -> throw new IllegalArgumentException("No fixture for " + kind);
            };
        }

        /** No client throws this for its provider. */
        private RuntimeException fault() {
            var fault = new IllegalStateException(FAULT_MESSAGE);
            // GitHub's client wraps its own faults like those of GitHub.
            return IntegrationKind.GITHUB.equals(kind)
                    ? new UncheckedIOException(new IOException("GitHub error", fault))
                    : fault;
        }

        private ProviderResourceAdapter github() {
            var app = mock(GitHubAppTokenService.class);
            when(app.isAppConfigured()).thenReturn(true);
            when(app.appId()).thenReturn(77L);
            when(app.installation(anyLong())).thenAnswer(call -> {
                inspect();
                if (!live.contains(call.getArgument(0, Long.class).toString()))
                    throw new InstallationNotFoundException(call.getArgument(0, Long.class));
                return new GitHubAppTokenService.AppInstallation(
                        call.getArgument(0, Long.class), "Organization", null, null, null);
            });
            doAnswer(call -> {
                        accept(call.getArgument(0, Long.class).toString());
                        return null;
                    })
                    .when(app)
                    .deleteInstallation(anyLong());
            return new GitHubResourceAdapter(app);
        }

        private ProviderResourceAdapter gitlab(ConnectionResources resources) {
            var client = mock(GitLabWebhookClient.class);
            when(client.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                    .thenAnswer(call -> {
                        inspect();
                        return live.stream()
                                .map(id -> new WebhookInfo(Long.parseLong(id), hookUrl(id.equals(freshRemoteKey()))))
                                .toList();
                    });
            when(client.deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any()))
                    .thenAnswer(call -> {
                        call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                        accept(call.getArgument(3, Long.class).toString());
                        return terminal;
                    });
            var factory = new StaticListableBeanFactory();
            factory.addBean("client", client);
            return new GitLabResourceAdapter(
                    factory.getBeanProvider(GitLabWebhookClient.class),
                    factory.getBeanProvider(GitLabTokenRotationClient.class),
                    resources,
                    new InstanceWebhooksFixture(URLS));
        }

        private ProviderResourceAdapter outline(ConnectionResources resources) {
            var client = mock(OutlineWebhookClient.class);
            when(client.listWebhookSubscriptions(anyString(), anyString())).thenAnswer(call -> {
                inspect();
                return live.stream()
                        .map(id -> new Subscription(id, null, hookUrl(id.equals(freshRemoteKey())), null))
                        .toList();
            });
            when(client.deleteWebhookSubscription(anyString(), anyString(), anyString()))
                    .thenAnswer(call -> {
                        if (deleteUnavailable) throw unanswered();
                        accept(call.getArgument(2));
                        return terminal;
                    });
            return new OutlineResourceAdapter(
                    new StaticListableBeanFactory(Map.of("outline", client))
                            .getBeanProvider(OutlineWebhookClient.class),
                    resources,
                    URLS,
                    new InstanceWebhooksFixture(URLS));
        }

        private ProviderResourceAdapter slack(ConnectionResources resources) {
            var client = mock(SlackOAuthClient.class);
            when(client.botIdentity(anyString())).thenAnswer(call -> {
                inspect();
                String token = call.getArgument(0);
                if (!live.contains(token)) throw new SlackOAuthException("token_revoked");
                return new SlackOAuthClient.BotIdentity(
                        true, team(), token.equals(freshRemoteKey()) ? freshBot() : oldBot(), null);
            });
            doAnswer(call -> {
                        accept(call.getArgument(1));
                        return null;
                    })
                    .when(client)
                    .revokeStrict(anyString(), anyString());
            return new SlackResourceAdapter(
                    new StaticListableBeanFactory(Map.of("slack", client)).getBeanProvider(SlackOAuthClient.class),
                    resources);
        }
    }

    private static final class SimulatedCrash extends Error {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    private static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-11-13T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
