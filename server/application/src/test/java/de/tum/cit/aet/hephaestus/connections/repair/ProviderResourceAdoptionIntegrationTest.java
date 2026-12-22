package de.tum.cit.aet.hephaestus.connections.repair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineDeliveryUrl;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineWebhookSubscription;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.slack.SlackHeldResources;
import de.tum.cit.aet.hephaestus.connections.slack.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.slack.SlackOAuthException;
import de.tum.cit.aet.hephaestus.connections.slack.SlackResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.InstallationWebhooksFixture;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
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
    private ProviderResourceRepairRepository rows;

    @Autowired
    private ConnectionProviderRepairRepository references;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionHooks hooks;

    @Autowired
    private IntegrationAttentionService attention;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private CredentialReader credentials;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private JdbcTemplate jdbc;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final List<UUID> created = new ArrayList<>();

    @AfterEach
    void removeOwnFences() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            for (UUID id : created) {
                references.deleteAll(references.findByRepair_Id(id));
                rows.deleteById(id);
            }
        });
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void anAcceptedLateRemovalCannotDestroyAnAdmittedReplacement(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        List<UUID> pending = request(context, old);
        assertThat(pending).isNotEmpty();
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        if (kind == IntegrationKind.SLACK) {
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
                .isEqualTo(IntegrationState.ACTIVE);
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        if (kind == IntegrationKind.SLACK) {
            assertThat(provider.botActive.get(provider.oldBot())).isFalse();
            assertThat(provider.botActive.get(provider.freshBot())).isTrue();
            assertThat(provider.botMemberships.get(provider.oldBot())).isEmpty();
            assertThat(provider.botMemberships.get(provider.freshBot())).containsExactly("fresh-channel");
        }
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void aLiveOwnerInAnotherWorkspacePreventsRemoval(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        // Slack's replacement token still holds the same bot user. Other adapters share the exact resource.
        Connection holder =
                owner(provider, kind == IntegrationKind.SLACK, kind == IntegrationKind.SLACK, IntegrationState.ACTIVE);
        assertThat(request(context, old)).isEmpty();
        assertThat(provider.accepted).isEmpty();
        assertThat(connections
                        .findByIdAndWorkspaceId(holder.getId(), holder.getWorkspaceId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(IntegrationState.ACTIVE);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldRemoveARegistrationThatReturnsAfterUninstall(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        UUID intent = begin(context, provider, owner, provider.freshId);
        provider.live.add(provider.freshRemoteKey());
        context.transactions().executeWithoutResult(status -> {
            Connection current = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(current, IntegrationState.UNINSTALLED);
        });
        Boolean adopted = context.transactions()
                .execute(status -> context.registrations()
                        .completeRegistration(
                                owner.getWorkspaceId(),
                                owner.getId(),
                                intent,
                                provider.hook(provider.freshId),
                                ignored -> provider.holding(owner, provider.freshId)));
        assertThat(adopted).isFalse();
        List<UUID> cleanup =
                references.findByWorkspaceIdAndConnection_Id(owner.getWorkspaceId(), owner.getId()).stream()
                        .map(ref -> ref.getRepair().getId())
                        .toList();
        created.addAll(cleanup);
        assertThat(rows.existsById(intent)).isFalse();
        assertThat(cleanup).isNotEmpty();
        provider.terminal = true;
        cleanup.forEach(context.dispatcher()::dispatch);
        // The late response removes only the hook that it created.
        assertThat(provider.live).containsExactly(provider.oldRemoteKey());
        assertThat(connections
                        .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(IntegrationState.UNINSTALLED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldRetireTheOldHookOnlyWhenItsReplacementIsAdopted(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        provider.terminal = true;
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);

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
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldCloseOnlyTheRegistrationThatCreatedNothing(IntegrationKind kind) {
        for (IntegrationState state : List.of(IntegrationState.ACTIVE, IntegrationState.UNINSTALLED)) {
            Wire provider = new Wire(kind);
            Context context = context(provider.adapter);
            Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
            UUID intent = begin(context, provider, owner, provider.freshId);
            if (state != IntegrationState.ACTIVE) {
                context.transactions()
                        .executeWithoutResult(status -> ConnectionFixtures.reachState(current(owner), state));
            }

            // The second call finds the registration closed.
            for (int call = 0; call < 2; call++) {
                context.transactions()
                        .executeWithoutResult(status -> context.registrations()
                                .cancelRegistration(owner.getWorkspaceId(), owner.getId(), intent));
            }

            assertThat(rows.existsById(intent)).isFalse();
            assertThat(captured(context, owner)).as(state.name()).isEmpty();
            assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldBeginNoRegistrationForAConnectionThatChangedSinceTheCallerReadIt(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection rekeyed = owner(provider, false, false, IntegrationState.ACTIVE);
        context.transactions()
                .executeWithoutResult(
                        status -> current(rekeyed).setCredentials(new BearerToken("next-key", null), converter));
        Wire other = new Wire(kind);
        Connection disconnected = owner(other, false, false, IntegrationState.ACTIVE);
        context.transactions()
                .executeWithoutResult(
                        status -> ConnectionFixtures.reachState(current(disconnected), IntegrationState.UNINSTALLED));

        assertThatThrownBy(() -> begin(context, provider, rekeyed, provider.freshId))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> begin(context, other, disconnected, other.freshId))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(captured(context, rekeyed)).isEmpty();
        assertThat(captured(context, disconnected)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldRemoveOnlyItsOwnHookWhenASlowerRegistrationReturnsAfterANewerOne(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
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
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldNotAdoptAHookThatWasRequestedBeforeAReconnect(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        UUID intent = begin(context, provider, owner, provider.freshId);
        context.transactions().executeWithoutResult(status -> {
            Connection reconnected = current(owner);
            ConnectionFixtures.reachState(reconnected, IntegrationState.UNINSTALLED);
            ConnectionFixtures.reachState(reconnected, IntegrationState.ACTIVE);
        });

        assertThat(complete(context, provider, owner, intent, provider.freshId)).isFalse();

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        assertThat(captured(context, owner))
                .extracting(removal -> removal.resource().resourceId())
                .containsExactly(provider.freshRemoteKey());
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldBeginNoRegistrationWhenAnotherHookWasStoredMeanwhile(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        context.transactions()
                .executeWithoutResult(status -> hooks.replace(
                        current(owner),
                        provider.holding(owner, provider.oldId),
                        provider.holding(owner, provider.freshId)));

        assertThatThrownBy(() -> begin(context, provider, owner, provider.freshId + 1))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.freshId));
        assertThat(captured(context, owner)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldNotRetireAReplacedHookThatAnotherWorkspaceHolds(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        owner(provider, false, false, IntegrationState.ACTIVE);

        UUID intent = begin(context, provider, owner, provider.freshId);
        assertThat(complete(context, provider, owner, intent, provider.freshId)).isTrue();

        assertThat(captured(context, owner)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldNotAdoptAHookWhileADisconnectCommits(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        UUID intent = begin(context, provider, owner, provider.freshId);
        HeldTransaction disconnect = HeldTransaction.holdIn(context.transactions(), jdbc, () -> {
            Connection leaving = current(owner);
            context.registrations().requestRemoval(leaving);
            ConnectionFixtures.reachState(leaving, IntegrationState.UNINSTALLED);
        });

        var completing =
                CompletableFuture.supplyAsync(() -> complete(context, provider, owner, intent, provider.freshId));
        disconnect.commitAfter(completing, () -> assertThat(completing.isDone()).isFalse());

        assertThat(completing.get(20, TimeUnit.SECONDS)).isFalse();
        assertThat(current(owner).getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(captured(context, owner))
                .extracting(removal -> removal.resource().resourceId())
                .containsExactlyInAnyOrder(provider.oldRemoteKey(), provider.freshRemoteKey());
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldSerializeCrossWorkspaceAdoptionBehindCapturedRemoval(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        HeldTransaction capture = HeldTransaction.holdIn(context.transactions(), jdbc, () -> request(context, old));
        var adopting = CompletableFuture.supplyAsync(() -> adopt(context, provider, false, false));
        capture.commitAfter(adopting, () -> assertThat(adopting.isDone()).isFalse());
        assertThatThrownBy(() -> adopting.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
        assertThat(provider.accepted).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldObserveACrossWorkspaceOwnerThatCommitsBeforeRemoval(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        HeldTransaction adoption =
                HeldTransaction.holdIn(context.transactions(), jdbc, () -> adopt(context, provider, false, false));
        var capture = CompletableFuture.supplyAsync(() -> request(context, old));
        adoption.commitAfter(capture, () -> assertThat(capture.isDone()).isFalse());
        assertThat(capture.get(20, TimeUnit.SECONDS)).isEmpty();
        assertThat(provider.accepted).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldLeaveAHookAtAnotherPublicAddressAfterADisconnect(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        provider.receiver = ORIGINAL;
        provider.terminal = true;
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.UNINSTALLED);

        List<UUID> pending = request(context, owner);
        pending.forEach(context.dispatcher()::dispatch);

        assertThat(provider.accepted).isEmpty();
        assertThat(provider.live).containsExactly(provider.oldRemoteKey());
        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        assertThat(pending)
                .singleElement()
                .satisfies(id -> assertThat(rows.findById(id).orElseThrow().getState())
                        .isEqualTo(ProviderResourceRepair.State.CONFIRMATION_REQUIRED));
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldRetainEveryFenceWhenTheProviderHidesItsTargetBehind404(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        List<UUID> pending = request(context, old);
        provider.readUnavailable = true;
        pending.forEach(context.dispatcher()::dispatch);
        assertThat(pending).allMatch(rows::existsById);
        assertThat(provider.accepted).isEmpty();
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        assertThat(adopt(context, provider, true, false).getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldResumeEachAdapterAfterACrashBeforeDispatchWithoutLosingItsFence(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        List<UUID> pending = request(context, owner(provider, false, false, IntegrationState.UNINSTALLED));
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
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldRetainEachAdaptersFenceAfterACrashFollowingRemoteDispatch(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        List<UUID> pending = request(context, owner(provider, false, false, IntegrationState.UNINSTALLED));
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
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldRefuseTheIdentityOfARemovalThatNoRepairCapturedYet(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        requestTeardown(old, true);
        assertThatThrownBy(() -> adopt(context, provider, false, false)).isInstanceOf(ResponseStatusException.class);
        assertThat(provider.accepted).isEmpty();
        assertThat(adopt(context, provider, true, false).getState()).isEqualTo(IntegrationState.ACTIVE);
        requestTeardown(old, false);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB"})
    void shouldWaitForTheResourceIdentityBeforeLockingTheConnectionForReconnect(IntegrationKind kind) throws Exception {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        HeldTransaction identity = HeldTransaction.holdIn(
                context.transactions(),
                jdbc,
                () -> context.repairs().coordinate(context.resources().held(old)));
        var reconnect = CompletableFuture.supplyAsync(() -> connectionAdmin.createInlineConnection(
                old.getWorkspaceId(),
                IntegrationKind.GITLAB,
                provider.inline(old, "fresh-credential-" + old.getId()),
                null));
        identity.commitAfter(
                reconnect,
                () -> new TransactionTemplate(manager)
                        .executeWithoutResult(status -> assertThat(jdbc.queryForObject(
                                        "SELECT id FROM connection WHERE workspace_id = ? AND id = ? FOR UPDATE NOWAIT",
                                        Long.class,
                                        old.getWorkspaceId(),
                                        old.getId()))
                                .isEqualTo(old.getId())));
        assertThat(reconnect.get(20, TimeUnit.SECONDS).connection().getState()).isEqualTo(IntegrationState.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldResolveAuthenticatedAppAbsenceOnlyBeforeAnyPossibleDispatch(boolean previouslyDispatched) {
        Wire provider = new Wire(IntegrationKind.GITHUB);
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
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
                    .isEqualTo(ProviderResourceRepair.State.CONFIRMATION_REQUIRED);
        } else {
            assertThat(rows.existsById(id)).isFalse();
            assertThat(provider.accepted).isEmpty();
        }
    }

    @Test
    void shouldRetryOnlyTheConnectionWhoseAuthorizationWasRestoredWithoutWaitingForBackoff() {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        provider.terminal = true;
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        UUID id = request(context, old).getFirst();
        Wire unrelated = new Wire(IntegrationKind.OUTLINE);
        UUID other = request(context, owner(unrelated, false, false, IntegrationState.UNINSTALLED))
                .getFirst();
        context.transactions().executeWithoutResult(status -> {
            for (UUID rowId : List.of(id, other)) {
                var row = rows.findById(rowId).orElseThrow();
                for (int i = 0; i < 7; i++) {
                    row.transition(
                            ProviderResourceRepair.State.CHECKING,
                            context.clock().instant());
                    row.transition(
                            ProviderResourceRepair.State.NEEDS_AUTHORIZATION,
                            context.clock().instant());
                }
            }
        });
        Instant delayed = rows.findById(other).orElseThrow().getNextAttemptAt();
        context.dispatcher().dispatch(id);
        assertThat(provider.accepted).isEmpty();
        var restored = new ConnectionCredentialsReplacedEvent(old.getId(), old.getWorkspaceId(), old.getKind());
        context.transactions()
                .executeWithoutResult(status -> rows.findById(id)
                        .orElseThrow()
                        .transition(
                                ProviderResourceRepair.State.CHECKING,
                                context.clock().instant()));
        assertThatThrownBy(() -> context.dispatcher().on(restored))
                .isInstanceOf(TransientDataAccessResourceException.class);
        assertThat(provider.accepted).isEmpty();
        context.transactions()
                .executeWithoutResult(status -> rows.findById(id)
                        .orElseThrow()
                        .transition(
                                ProviderResourceRepair.State.NEEDS_AUTHORIZATION,
                                context.clock().instant()));
        context.dispatcher().on(restored);
        assertThat(rows.existsById(id)).isFalse();
        assertThat(provider.live).doesNotContain(provider.oldRemoteKey());
        assertThat(rows.findById(other).orElseThrow().getNextAttemptAt()).isEqualTo(delayed);
        assertThat(rows.findById(other).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.NEEDS_AUTHORIZATION);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldWakeRemovalThroughAnActualInlineReconnect(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection old = Objects.requireNonNull(context.transactions().execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("inline-wake-" + UUID.randomUUID()));
            String instance = kind == IntegrationKind.GITLAB ? "99" : provider.origin();
            var owner = new Connection(workspace.getId(), kind, instance, provider.config(false, false));
            ConnectionFixtures.reachState(owner, IntegrationState.UNINSTALLED);
            owner.setCredentials(provider.credential(false), converter);
            return hold(connections.saveAndFlush(owner), provider, provider.oldId);
        }));
        UUID id = request(context, old).getFirst();
        jdbc.update(
                "UPDATE provider_resource_repair SET state='NEEDS_AUTHORIZATION', next_attempt_at=clock_timestamp()+interval '1 hour' WHERE id=?",
                id);
        long before = rows.findById(id).orElseThrow().getAttemptEpoch();
        long generation = old.getCredentialsGeneration();
        long lifecycle = old.getLifecycleGeneration();

        var result = connectionAdmin.createInlineConnection(
                old.getWorkspaceId(), kind, provider.inline(old, "restored-" + UUID.randomUUID()), null);
        Connection reconnected = result.connection();

        assertThat(result.created()).isFalse();
        assertThat(reconnected.getId()).isEqualTo(old.getId());
        assertThat(reconnected.getState()).isEqualTo(IntegrationState.ACTIVE);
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
        Wire provider = new Wire(IntegrationKind.GITLAB);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        long workspace = owner.getWorkspaceId();
        attention.observeCredential(IntegrationKind.GITLAB, workspace, provider.oldRemoteKey(), true);
        assertThat(ConnectionFixtures.problemsOf(current(owner)))
                .containsExactly(ConnectionProblemType.CREDENTIAL_REFUSED);

        var refused = current(owner);
        assertThat(replaceToken.replace(
                        workspace,
                        IntegrationKind.GITLAB,
                        new BearerToken("fresh-" + UUID.randomUUID(), null),
                        refused.grant(),
                        Cause.credentialReplaced(owner.getId(), null)))
                .isPresent();

        Connection replaced = current(owner);
        assertThat(replaced.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(ConnectionFixtures.problemsOf(replaced)).isEmpty();
        assertThat(hooksOf(owner)).isEqualTo(provider.holding(owner, provider.oldId));
        assertThat(references.findByWorkspaceIdAndConnection_Id(workspace, owner.getId()))
                .isEmpty();

        context.transactions()
                .executeWithoutResult(status -> context.repairs()
                        .requireAdoptableChange(
                                current(owner), current(owner).getConfig(), new BearerToken("next", null)));
        context.transactions()
                .executeWithoutResult(
                        status -> context.repairs().requireAdoptableHooks(List.of(provider.hook(provider.oldId))));
    }

    @Test
    void shouldWakeRemovalEvenWhileRegistrationDiscoveryKeepsFailing() {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        provider.terminal = true;
        Context context = context(provider.adapter);
        Connection old = owner(provider, false, false, IntegrationState.UNINSTALLED);
        UUID id = request(context, old).getFirst();
        UUID registration = Objects.requireNonNull(context.transactions().execute(status -> {
            var marker = new Resource(
                    IntegrationKind.OUTLINE,
                    provider.origin(),
                    ProviderResourceAdapter.ResourceType.REGISTRATION,
                    "subscriptions",
                    UUID.randomUUID().toString(),
                    ProviderResourceAdapter.fingerprint(provider.hookUrl(false)));
            var row = rows.saveAndFlush(
                    new ProviderResourceRepair(marker, context.clock().instant()));
            references.save(new ConnectionProviderRepair(old, row));
            return row.getId();
        }));
        context.clock().now = context.clock()
                .instant()
                .plus(ProviderResourceRepair.REGISTRATION_OPEN)
                .plusSeconds(1);
        provider.readUnavailable = true;
        context.dispatcher().dispatch(registration);
        assertThat(rows.findById(registration).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        provider.readUnavailable = false;
        context.transactions().executeWithoutResult(status -> {
            var removal = rows.findById(id).orElseThrow();
            removal.transition(
                    ProviderResourceRepair.State.CHECKING, context.clock().instant());
            removal.transition(
                    ProviderResourceRepair.State.NEEDS_AUTHORIZATION,
                    context.clock().instant());
        });

        context.dispatcher()
                .on(new ConnectionCredentialsReplacedEvent(old.getId(), old.getWorkspaceId(), old.getKind()));

        assertThat(rows.existsById(id)).isFalse();
        assertThat(rows.findById(registration).orElseThrow().getState())
                .isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
    }

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldTryARemovalAgainAfterAFaultOfHephaestusBeforeItsRequest(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        List<UUID> pending = request(context, owner(provider, false, false, IntegrationState.UNINSTALLED));
        provider.faultBeforeRead = true;

        try (LogCapture log = new LogCapture(ProviderResourceRepairDispatcher.class)) {
            pending.forEach(context.dispatcher()::dispatch);

            assertThat(log.events("integration.provider_repair.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("error.type", IllegalStateException.class.getName())
                            .containsEntry("integration.kind", kind.name())
                            .extractingByKey("provider_repair.id")
                            .isIn(pending.stream().map(UUID::toString).toList()))
                    .asString()
                    .doesNotContain(FAULT_MESSAGE);
            assertThat(log.messagesAtLeast(Level.TRACE)).noneMatch(message -> message.contains(FAULT_MESSAGE));
        }

        assertThat(provider.accepted).isEmpty();
        assertThat(attempts(context, kind, "internal_error")).isEqualTo(1);
        // Slack's bot user stays for an admin: Hephaestus never removes it.
        assertThat(pending)
                .filteredOn(id -> state(id) != ProviderResourceRepair.State.CONFIRMATION_REQUIRED)
                .singleElement()
                .satisfies(id -> {
                    var row = rows.findById(id).orElseThrow();
                    assertThat(row.getState()).isEqualTo(ProviderResourceRepair.State.PENDING);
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
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldKeepTheOutcomeOpenAfterAFaultOfHephaestusThatFollowsTheRequest(IntegrationKind kind) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        List<UUID> pending = request(context, owner(provider, false, false, IntegrationState.UNINSTALLED));
        provider.faultAfterAccept = true;

        pending.forEach(context.dispatcher()::dispatch);

        assertThat(provider.accepted).containsExactly(provider.oldRemoteKey());
        assertThat(attempts(context, kind, "internal_error")).isEqualTo(1);
        assertThat(pending)
                .filteredOn(id -> state(id) != ProviderResourceRepair.State.CONFIRMATION_REQUIRED)
                .singleElement()
                .satisfies(id -> assertThat(state(id)).isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION));
    }

    @ParameterizedTest
    @CsvSource({"GITLAB,false", "GITLAB,true", "OUTLINE,false", "OUTLINE,true"})
    void shouldDiscoverARegistrationOnlyAfterANewCredentialReplacesAMissingOrRefusedOne(
            IntegrationKind kind, boolean refused) {
        Wire provider = new Wire(kind);
        Context context = context(provider.adapter);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        UUID registration = begin(context, provider, owner, provider.freshId);
        provider.live.add(provider.freshRemoteKey());
        provider.refused = refused;
        context.transactions().executeWithoutResult(status -> {
            Connection leaving = current(owner);
            ConnectionFixtures.reachState(leaving, IntegrationState.UNINSTALLED);
            if (!refused) leaving.setCredentials(null, converter);
        });
        context.clock().now = context.clock()
                .instant()
                .plus(ProviderResourceRepair.REGISTRATION_OPEN)
                .plusSeconds(1);

        context.dispatcher().dispatch(registration);

        assertThat(state(registration)).isEqualTo(ProviderResourceRepair.State.NEEDS_AUTHORIZATION);
        assertThat(attempts(context, kind, "needs_authorization")).isEqualTo(1);

        provider.refused = false;
        context.transactions()
                .executeWithoutResult(
                        status -> current(owner).setCredentials(new BearerToken("next-key", null), converter));
        context.dispatcher().on(new ConnectionCredentialsReplacedEvent(owner.getId(), owner.getWorkspaceId(), kind));

        // Discovery ran without a wait for the backoff.
        assertThat(state(registration)).isEqualTo(ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        assertThat(rows.findById(registration).orElseThrow().getAttemptEpoch()).isEqualTo(2);
    }

    @Test
    void shouldAskForAuthorizationWhenNoAdapterCanDiscoverTheRegistration() {
        Wire provider = new Wire(IntegrationKind.OUTLINE);
        Connection owner = owner(provider, false, false, IntegrationState.ACTIVE);
        UUID registration = begin(context(provider.adapter), provider, owner, provider.freshId);
        Context other = context(new Wire(IntegrationKind.GITLAB).adapter);
        other.clock().now = other.clock()
                .instant()
                .plus(ProviderResourceRepair.REGISTRATION_OPEN)
                .plusSeconds(1);

        other.dispatcher().dispatch(registration);

        assertThat(state(registration)).isEqualTo(ProviderResourceRepair.State.NEEDS_AUTHORIZATION);
        assertThat(attempts(other, IntegrationKind.OUTLINE, "needs_authorization"))
                .isEqualTo(1);
    }

    private ProviderResourceRepair.State state(UUID repair) {
        return rows.findById(repair).orElseThrow().getState();
    }

    private static double attempts(Context context, IntegrationKind kind, String outcome) {
        return context.metrics()
                .get(ConnectionMetrics.INTEGRATION_PROVIDER_REPAIR_ATTEMPTS)
                .tags("kind", kind.name().toLowerCase(Locale.ROOT), "outcome", outcome)
                .counter()
                .count();
    }

    /** Stores the request that a disconnect of an earlier release left without a repair row. */
    private void requestTeardown(Connection connection, boolean requested) {
        jdbc.update(
                "UPDATE connection SET provider_teardown_requested_at = CASE WHEN ? THEN now() END"
                        + " WHERE workspace_id = ? AND id = ?",
                requested,
                connection.getWorkspaceId(),
                connection.getId());
    }

    /** Records the intent to create the hook {@code id}, for the connection as {@code owner} and its old hook were read. */
    private UUID begin(Context context, Wire provider, Connection owner, long id) {
        Resource registration = new Resource(
                provider.kind,
                provider.origin(),
                ProviderResourceAdapter.ResourceType.REGISTRATION,
                provider.kind == IntegrationKind.GITLAB ? "99" : "",
                UUID.randomUUID().toString(),
                ProviderResourceAdapter.fingerprint(provider.hookUrl(id != provider.oldId)));
        UUID intent = Objects.requireNonNull(context.transactions()
                .execute(status -> context.registrations()
                        .beginRegistration(
                                owner.getWorkspaceId(),
                                owner.getId(),
                                owner.getLifecycleGeneration(),
                                owner.getCredentialsGeneration(),
                                provider.holding(owner, provider.oldId),
                                registration)));
        created.add(intent);
        return intent;
    }

    private boolean complete(Context context, Wire provider, Connection owner, UUID intent, long id) {
        return Boolean.TRUE.equals(context.transactions()
                .execute(status -> context.registrations()
                        .completeRegistration(
                                owner.getWorkspaceId(),
                                owner.getId(),
                                intent,
                                provider.hook(id),
                                ignored -> provider.holding(owner, id))));
    }

    /** What the connection leaves to repair, read inside a transaction: the repair behind a reference is lazy. */
    private record Captured(UUID id, Resource resource) {}

    private List<Captured> captured(Context context, Connection owner) {
        List<Captured> found = Objects.requireNonNull(context.transactions()
                .execute(status ->
                        references.findByWorkspaceIdAndConnection_Id(owner.getWorkspaceId(), owner.getId()).stream()
                                .map(ConnectionProviderRepair::getRepair)
                                .map(repair -> new Captured(repair.getId(), repair.resource()))
                                .toList()));
        found.forEach(repair -> created.add(repair.id()));
        return found;
    }

    private HookSet hooksOf(Connection connection) {
        return hooks.find(connection.getWorkspaceId(), connection.getId());
    }

    /** Stores the hook {@code id} for a new connection, in the caller's transaction. */
    private Connection hold(Connection connection, Wire provider, long id) {
        if (connection.getConfig().holdsHooks())
            hooks.replace(connection, HookSet.NONE, provider.holding(connection, id));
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
            context.registrations().requestRemoval(current);
            return references.findByWorkspaceIdAndConnection_Id(owner.getWorkspaceId(), owner.getId()).stream()
                    .map(reference -> reference.getRepair().getId())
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
            context.repairs()
                    .requireAdoptable(
                            new ConnectionTarget(provider.kind, workspace.getId(), provider.instanceKey(fresh), null),
                            config,
                            credential);
            long hook = fresh ? provider.freshId : provider.oldId;
            if (config.holdsHooks()) {
                List<Resource> adopted = List.of(provider.hook(hook));
                context.repairs().coordinate(adopted);
                context.repairs().requireAdoptableHooks(adopted);
            }
            Connection connection =
                    new Connection(workspace.getId(), provider.kind, provider.instanceKey(fresh), config);

            connection.setCredentials(credential, converter);
            ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
            return hold(connections.saveAndFlush(connection), provider, hook);
        }));
    }

    private Connection owner(Wire provider, boolean fresh, boolean sameBot, IntegrationState state) {
        return Objects.requireNonNull(new TransactionTemplate(manager).execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                    "repair-owner-" + UUID.randomUUID().toString().substring(0, 8)));
            Connection connection = new Connection(
                    workspace.getId(), provider.kind, provider.instanceKey(fresh), provider.config(fresh, sameBot));
            connection.setCredentials(provider.credential(fresh), converter);
            ConnectionFixtures.reachState(connection, state);
            return hold(connections.saveAndFlush(connection), provider, fresh ? provider.freshId : provider.oldId);
        }));
    }

    private Context context(ProviderResourceAdapter adapter) {
        var factory = new StaticListableBeanFactory();
        factory.addBean("provider", adapter);
        TestClock clock = new TestClock();
        var resources = new ConnectionResources(connections, hooks, credentials, HeldResourcesFixture.ofEachKind(URLS));
        ProviderResourceRepairs coordination = new ProviderResourceRepairs(
                rows,
                references,
                connections,
                resources,
                factory.getBeanProvider(ProviderResourceAdapter.class),
                mock(WorkspaceSummaryQuery.class),
                clock);
        ReflectionTestUtils.setField(coordination, "entityManager", Objects.requireNonNull(entities));
        var transactionsAdvice = new TransactionInterceptor();
        transactionsAdvice.setTransactionManager(manager);
        transactionsAdvice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(coordination);
        proxy.addAdvice(transactionsAdvice);
        ProviderResourceRepairs transactionalCoordination = (ProviderResourceRepairs) proxy.getProxy();
        var removals = new ProviderResourceRemovals(
                rows, references, connections, resources, transactionalCoordination, event -> {}, clock);
        ProviderResourceRegistrations registrations = new ProviderResourceRegistrations(
                rows,
                references,
                connections,
                hooks,
                resources,
                transactionalCoordination,
                removals,
                () -> true,
                event -> {},
                clock);
        ReflectionTestUtils.setField(registrations, "entityManager", Objects.requireNonNull(entities));
        var registrationProxy = new ProxyFactory(registrations);
        registrationProxy.addAdvice(transactionsAdvice);
        ProviderResourceRegistrations transactionalRegistrations =
                (ProviderResourceRegistrations) registrationProxy.getProxy();
        MeterRegistry metrics = new SimpleMeterRegistry();
        ProviderResourceRepairDispatcher dispatcher = new ProviderResourceRepairDispatcher(
                rows,
                references,
                resources,
                transactionalCoordination,
                transactionalRegistrations,
                () -> true,
                manager,
                clock,
                metrics);
        ReflectionTestUtils.setField(dispatcher, "entityManager", Objects.requireNonNull(entities));
        return new Context(
                resources, coordination, registrations, dispatcher, new TransactionTemplate(manager), clock, metrics);
    }

    private record Context(
            ConnectionResources resources,
            ProviderResourceRepairs repairs,
            ProviderResourceRegistrations registrations,
            ProviderResourceRepairDispatcher dispatcher,
            TransactionTemplate transactions,
            TestClock clock,
            MeterRegistry metrics) {}

    private static final class Wire {
        final IntegrationKind kind;
        final long oldId = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), Long.MAX_VALUE - 3) + 1;
        final long freshId = oldId + 1;
        final String oldRoute = UUID.randomUUID().toString();
        final String freshRoute = UUID.randomUUID().toString();
        final Map<Holding, HookSet> holdings = new ConcurrentHashMap<>();
        final Set<String> live = ConcurrentHashMap.newKeySet();
        final List<String> accepted = new CopyOnWriteArrayList<>();
        final Map<String, Set<String>> botMemberships = new ConcurrentHashMap<>();
        final Map<String, Boolean> botActive = new ConcurrentHashMap<>();
        final ProviderResourceAdapter adapter;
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
            adapter = switch (kind) {
                case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
                case GITHUB -> github();
                case GITLAB -> gitlab();
                case SLACK -> slack();
                case OUTLINE -> outline();
            };
        }

        String oldRemoteKey() {
            return kind == IntegrationKind.SLACK ? "old-token-" + oldId : Long.toString(oldId);
        }

        String freshRemoteKey() {
            return kind == IntegrationKind.SLACK ? "fresh-token-" + oldId : Long.toString(freshId);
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
            return switch (kind) {
                case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
                case GITHUB -> "https://github.com";
                case GITLAB -> "https://gitlab.example.test";
                case SLACK -> "https://slack.com";
                case OUTLINE -> "https://outline.example.test";
            };
        }

        String instanceKey(boolean fresh) {
            return kind == IntegrationKind.SLACK ? team() : Long.toString(fresh ? freshId : oldId);
        }

        String hookUrl(boolean fresh) {
            return OutlineDeliveryUrl.of(receiver, "key/" + (fresh ? freshRoute : oldRoute))
                    .value();
        }

        CredentialBundle credential(boolean fresh) {
            return new BearerToken(fresh ? freshRemoteKey() : oldRemoteKey(), null);
        }

        ConnectInitiation.Inline inline(Connection previous, String token) {
            var credential = new BearerToken(token, null);
            String key = Objects.requireNonNull(previous.getInstanceKey());
            return switch (previous.getKind()) {
                case GITLAB -> new ConnectInitiation.ReconnectSource(credential, key);
                case OUTLINE -> new ConnectInitiation.Install(credential, key, new OutlineConfig(origin()));
                default -> throw new IllegalArgumentException("Expected an inline connection");
            };
        }

        ConnectionConfig config(boolean fresh, boolean sameBot) {
            long id = fresh ? freshId : oldId;
            return switch (kind) {
                case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
                case GITHUB -> new GitHubAppConfig(id, 77L, "org", origin());
                case GITLAB -> new GitLabConfig(origin(), 99L, null);
                case SLACK ->
                    new SlackConfig(
                            team(),
                            fresh && !sameBot ? freshBot() : oldBot(),
                            SlackHeldResources.tokenFingerprint(fresh ? freshRemoteKey() : oldRemoteKey()),
                            "Team",
                            null);
                case OUTLINE -> new OutlineConfig(origin());
            };
        }

        private record Holding(long connectionId, long hookId) {}

        /**
         * The hooks of {@code owner} after it adopted the hook {@code id}. Each call for the same connection answers the
         * same set. Another connection holds the same hook in a registration of its own.
         */
        HookSet holding(Connection owner, long id) {
            return holdings.computeIfAbsent(new Holding(Objects.requireNonNull(owner.getId()), id), ignored -> {
                boolean fresh = id != oldId;
                String ownership = ProviderResourceAdapter.fingerprint(hookUrl(fresh));
                if (kind == IntegrationKind.GITLAB) return ConnectionHookFixtures.groupHook(id, ownership);
                HookSet set = ConnectionHookFixtures.subscription(
                        Long.toString(id), "key/" + (fresh ? freshRoute : oldRoute));
                // Without a recorded URL, the route stands for the URL at this server.
                return receiver == URLS
                        ? set
                        : set.withOwnership(set.single().orElseThrow().id(), ownership);
            });
        }

        /** The hook {@code id}, as its registration requested it. */
        Resource hook(long id) {
            return new Resource(
                    kind,
                    origin(),
                    kind == IntegrationKind.GITLAB
                            ? ProviderResourceAdapter.ResourceType.GROUP_HOOK
                            : ProviderResourceAdapter.ResourceType.SUBSCRIPTION,
                    kind == IntegrationKind.GITLAB ? "99" : "",
                    Long.toString(id),
                    ProviderResourceAdapter.fingerprint(hookUrl(id != oldId)));
        }

        void completeAccepted() {
            for (String key : accepted) live.remove(key);
            if (kind == IntegrationKind.SLACK) {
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
            if (readUnavailable) throw answered(kind == IntegrationKind.GITHUB ? 403 : 404);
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
            return switch (kind) {
                case FIGMA -> throw new IllegalArgumentException("Figma has no provider installation");
                case GITHUB -> new UncheckedIOException(new IOException("GitHub error", failure));
                case GITLAB -> failure;
                case SLACK -> new SlackOAuthException("internal_error", failure);
                case OUTLINE -> new OutlineApiException("Outline error", failure);
            };
        }

        /** No client throws this for its provider. */
        private RuntimeException fault() {
            var fault = new IllegalStateException(FAULT_MESSAGE);
            // GitHub's client wraps its own faults like those of GitHub.
            return kind == IntegrationKind.GITHUB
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
                return mock(GitHubAppTokenService.AppInstallation.class);
            });
            doAnswer(call -> {
                        accept(call.getArgument(0, Long.class).toString());
                        return null;
                    })
                    .when(app)
                    .deleteInstallation(anyLong());
            return new GitHubResourceAdapter(app);
        }

        private ProviderResourceAdapter gitlab() {
            var client = mock(GitLabWebhookClient.class);
            when(client.listGroupWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                    .thenAnswer(call -> {
                        inspect();
                        return live.stream()
                                .map(id -> new WebhookInfo(Long.parseLong(id), hookUrl(id.equals(freshRemoteKey()))))
                                .toList();
                    });
            when(client.deregisterGroupWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong()))
                    .thenAnswer(call -> {
                        accept(call.getArgument(3, Long.class).toString());
                        return terminal;
                    });
            var factory = new StaticListableBeanFactory();
            factory.addBean("client", client);
            return new GitLabResourceAdapter(
                    factory.getBeanProvider(GitLabWebhookClient.class), new InstallationWebhooksFixture(URLS));
        }

        private ProviderResourceAdapter outline() {
            var client = mock(OutlineWebhookClient.class);
            when(client.listWebhookSubscriptions(anyString(), anyString())).thenAnswer(call -> {
                inspect();
                return live.stream()
                        .map(id -> new OutlineWebhookSubscription().id(id).url(hookUrl(id.equals(freshRemoteKey()))))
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
                    URLS,
                    new InstallationWebhooksFixture(URLS));
        }

        private ProviderResourceAdapter slack() {
            var client = mock(SlackOAuthClient.class);
            when(client.botIdentity(anyString())).thenAnswer(call -> {
                inspect();
                String token = call.getArgument(0);
                if (!live.contains(token)) throw new SlackOAuthException("token_revoked");
                return new SlackOAuthClient.BotIdentity(
                        true, team(), token.equals(freshRemoteKey()) ? freshBot() : oldBot(), null);
            });
            doAnswer(call -> {
                        accept(call.getArgument(0));
                        return null;
                    })
                    .when(client)
                    .revokeStrict(anyString());
            return new SlackResourceAdapter(
                    new StaticListableBeanFactory(Map.of("slack", client)).getBeanProvider(SlackOAuthClient.class));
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
