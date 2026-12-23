package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretTokenTest.releaseCandidateRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRegistrationResult;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenLifecycleService;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.Delivery;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.HookParent;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.logging.ShippedLogEncoder;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Unit tests for {@link GitLabWebhookService}. The service reads/writes the {@code GitLabConfig} on
 * the active GitLab Connection via {@link ConnectionService} and its webhooks via
 * {@link ProviderResourceRegistrations}; these tests back both in memory to avoid an integration test container.
 */
@Tag("unit")
class GitLabWebhookServiceTest extends BaseUnitTest {

    @Mock
    private ObjectProvider<GitLabWebhookClient> webhookClientProvider;

    @Mock
    private GitLabWebhookClient webhookClient;

    @Mock
    private WorkspaceProviderAccounts accounts;

    @Mock
    private ConnectionService connectionService;

    @Mock
    private ObjectProvider<GitLabTokenLifecycleService> tokenLifecycle;

    @Mock
    private ProviderResourceRegistrations operations;

    @Mock
    private RepositoryMonitorSources monitors;

    @Mock
    private ConnectionProblemService problem;

    @Mock
    private ObjectProvider<LockProvider> lockProvider;

    @Mock
    private LockProvider locks;

    /** The connection at one time. Any change of it supersedes an open registration. */
    private record State(GitLabConfig config, WebhookSet hooks) {}

    /** Each open registration, with the state that it started from. */
    private final Map<UUID, State> registrations = new HashMap<>();

    /** The webhooks that the connection holds. */
    private WebhookSet held = WebhookSet.NONE;

    /** The webhooks whose removal was captured, in order. */
    private final List<Resource> released = new ArrayList<>();

    private final Set<ConnectionProblemType> problems = EnumSet.noneOf(ConnectionProblemType.class);

    /** The projects that the refusal among {@link #problems} names. */
    private Set<Long> withoutWebhook = Set.of();

    private GitLabWebhookService webhookService;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final InstanceWebhooksFixture installation = new InstanceWebhooksFixture(URLS);

    @Mock
    private Connection connection;

    private SourceAccount workspace;
    private Map<Long, GitLabConfig> gitLabConfigs;
    private Map<Long, BearerToken> gitLabBearerTokens;

    private static final String API_ORIGIN = "https://app.example.com";
    private static final PublicApiUrls URLS =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create(API_ORIGIN + "/api")));
    private static final String OLD_ORIGIN = "https://old.example.com";
    private static final String KEY = "routing-key-for-webhook-service-tests-0123";
    private static final String NEXT_KEY = "next-routing-key-for-webhook-service-tests";
    private static final long CONNECTION_ID = 5L;
    private static final Set<ConnectionProblemType> DELIVERY_PROBLEMS =
            Set.of(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);
    private static final String CONNECTION_URL = API_ORIGIN + "/webhooks/gitlab/connections/" + CONNECTION_ID + "/";
    private static final long LIFECYCLE_GENERATION = 3L;
    private static final long CREDENTIALS_GENERATION = 7L;
    private static final UUID REGISTRATION = UUID.randomUUID();
    private static final UUID HOOK = UUID.randomUUID();
    private static final GitLabWebhookRoute ROUTE = route("my-org");

    /** What the credential of the stored group webhook names, for the group {@code groupPath}. */
    private static GitLabWebhookRoute route(String groupPath) {
        return new GitLabWebhookRoute(
                CONNECTION_ID, 1L, "https://gitlab.com", 42L, groupPath, REGISTRATION, HOOK, null);
    }

    /** What the credential of a created webhook proves at the URL that GitLab posts to. */
    private static GitLabWebhookRoute proven(GitLabWebhookSecretToken token, WebhookConfig config) {
        assertThat(config.url()).startsWith(CONNECTION_URL).doesNotContain("?");
        String[] named = config.url().substring(CONNECTION_URL.length()).split("/", -1);
        assertThat(named).hasSize(2);
        return token.verify(config.token(), CONNECTION_ID, named[0], named[1]).orElseThrow();
    }

    private GitLabWebhookSecretToken webhookSecretToken;
    private final List<WebhookInfo> hooks = new ArrayList<>();
    private final List<WebhookConfig> registered = new ArrayList<>();
    private long nextHookId = 100L;

    private static GitLabWebhookSecretToken credential(@Nullable String secret, @Nullable String previous) {
        return new GitLabWebhookSecretToken(new WebhookRoutingProperties(secret, previous));
    }

    private GitLabWebhookService service(GitLabWebhookSecretToken token) {
        var addresses = new GitLabWebhookAddresses(URLS, token, installation);
        var creation = new GitLabWebhookCreation(operations, installation);
        return new GitLabWebhookService(
                webhookClientProvider,
                addresses,
                creation,
                new GitLabProjectWebhooks(addresses, creation, operations, monitors),
                accounts,
                connectionService,
                operations,
                tokenLifecycle,
                problem,
                lockProvider,
                meters);
    }

    /** The webhook URL {@code token} issues for {@code route}. */
    private static String connectionUrl(GitLabWebhookSecretToken token, GitLabWebhookRoute route) {
        GitLabWebhookSecretToken.Issued issued = token.issue(route);
        return CONNECTION_URL + issued.keyId() + "/" + issued.routeId();
    }

    /** The URL of the webhook that a 1.0 release candidate registered for the owner of {@code route}. */
    private static String releaseCandidateUrl(String secret, GitLabWebhookRoute route) {
        return CONNECTION_URL + releaseCandidateRoute(secret, route);
    }

    private static GitLabWebhookRoute owner(
            long connectionId, long workspaceId, String origin, long groupId, String groupPath) {
        return new GitLabWebhookRoute(connectionId, workspaceId, origin, groupId, groupPath, REGISTRATION, HOOK, null);
    }

    private static String connectionUrl(GitLabWebhookSecretToken token) {
        return connectionUrl(token, ROUTE);
    }

    /** The group's webhooks as GitLab keeps them: listed, fetched, created and deleted through the client. */
    private void fakeGroupHooks() {
        lenient().when(webhookClientProvider.getIfAvailable()).thenReturn(webhookClient);
        // doAnswer, so it also replaces a stub that throws.
        lenient().doAnswer(inv -> List.copyOf(hooks)).when(webhookClient).listGroupWebhooks(1L, 42L);
        lenient()
                .when(webhookClient.getGroupWebhook(eq(1L), eq(42L), anyLong()))
                .thenAnswer(inv -> hooks.stream()
                        .filter(hook -> hook.id() == (long) inv.getArgument(2))
                        .findFirst());
        lenient()
                .when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                .thenAnswer(inv -> {
                    WebhookConfig config = inv.getArgument(2);
                    registered.add(config);
                    WebhookInfo hook = new WebhookInfo(nextHookId++, config.url());
                    hooks.add(hook);
                    return hook;
                });
    }

    private void storeHook(WebhookInfo hook) {
        hooks.add(hook);
        held = groupHook(hook.id(), ProviderResourceAdapter.fingerprint(hook.url()));
    }

    private void storeHook(long webhookId, String url) {
        storeHook(new WebhookInfo(webhookId, url));
    }

    /** A webhook of a 1.0 release candidate: its credential names no registration, and its ownership is not recorded. */
    private void storeHookWithoutOwnership(long webhookId, String url) {
        hooks.add(new WebhookInfo(webhookId, url));
        held = groupHook(webhookId, null);
    }

    private static WebhookSet groupHook(long webhookId, @Nullable String ownershipHash) {
        return WebhookSet.group(REGISTRATION, new WebhookSet.Hook(HOOK, null, Long.toString(webhookId), ownershipHash));
    }

    private @Nullable Long groupHookId() {
        return held.single().map(hook -> Long.valueOf(hook.nativeId())).orElse(null);
    }

    @BeforeEach
    void setUp() {
        lenient()
                .when(operations.beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any()))
                .thenAnswer(call -> {
                    requireHeld(call.getArgument(4));
                    requireProviderChanges();
                    UUID id = UUID.randomUUID();
                    registrations.put(id, new State(currentConfig(1L), held));
                    return id;
                });
        lenient()
                .when(operations.completeRegistration(anyLong(), anyLong(), any(), any(), any()))
                .thenAnswer(call -> adopt(Map.of(call.getArgument(2), call.getArgument(3)), call.getArgument(4)));
        lenient()
                .when(operations.completeRegistrations(anyLong(), anyLong(), any(), any()))
                .thenAnswer(call -> adopt(call.getArgument(2), call.getArgument(3)));
        lenient()
                .doAnswer(call -> registrations.remove((UUID) call.getArgument(2)))
                .when(operations)
                .cancelRegistration(anyLong(), anyLong(), any());
        lenient()
                .doAnswer(call -> {
                    registrations.remove((UUID) call.getArgument(2));
                    return released.add(call.getArgument(3));
                })
                .when(operations)
                .discardRegistration(anyLong(), anyLong(), any(), any());
        lenient()
                .when(operations.recordOwnership(anyLong(), anyLong(), any(), any(), any()))
                .thenAnswer(call -> {
                    held = held.withOwnership(call.getArgument(3), call.getArgument(4));
                    return true;
                });
        lenient().when(operations.hooks(1L, CONNECTION_ID)).thenAnswer(call -> held);
        lenient().when(lockProvider.getIfAvailable()).thenReturn(locks);
        lenient().when(locks.lock(any())).thenReturn(Optional.of(mock(SimpleLock.class)));
        lenient()
                .when(webhookClient.latestDelivery(anyLong(), any(), anyLong(), anyLong()))
                .thenReturn(Delivery.NO_EVENTS);
        webhookSecretToken = credential(KEY, null);
        webhookService = service(webhookSecretToken);
        lenient().when(connection.getId()).thenReturn(CONNECTION_ID);
        lenient().when(connection.getLifecycleGeneration()).thenReturn(LIFECYCLE_GENERATION);
        lenient().when(connection.getCredentialsGeneration()).thenReturn(CREDENTIALS_GENERATION);
        lenient().when(connection.getConfig()).thenAnswer(inv -> gitLabConfigs.get(1L));
        lenient()
                .when(connection.hasReported(any()))
                .thenAnswer(inv -> problems.contains(inv.<ConnectionProblemType>getArgument(0)));
        lenient()
                .doAnswer(inv -> inv.<Boolean>getArgument(3)
                        ? problems.remove(inv.<ConnectionProblemType>getArgument(2))
                        : problems.add(inv.getArgument(2)))
                .when(problem)
                .report(eq(CONNECTION_ID), eq(1L), any(), anyBoolean());
        lenient()
                .doAnswer(inv -> {
                    withoutWebhook = inv.getArgument(2);
                    return problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
                })
                .when(problem)
                .reportRefusedWebhooks(eq(CONNECTION_ID), eq(1L), any());
        lenient()
                .when(connection.projectsWithoutWebhook())
                .thenAnswer(inv ->
                        problems.contains(ConnectionProblemType.WEBHOOK_UNAVAILABLE) ? withoutWebhook : Set.of());
        lenient()
                .doAnswer(inv -> {
                    if (!held.equals(inv.getArgument(2))) return null;
                    if (inv.<Boolean>getArgument(4)) problems.removeAll(DELIVERY_PROBLEMS);
                    problems.addAll(inv.<Set<ConnectionProblemType>>getArgument(3));
                    return null;
                })
                .when(problem)
                .observeDeliveries(eq(CONNECTION_ID), eq(1L), any(), any(), anyBoolean());
        lenient()
                .when(connectionService.findActive(anyLong(), eq(IntegrationKind.GITLAB)))
                .thenAnswer(inv -> gitLabConfigs.containsKey((long) inv.getArgument(0))
                        ? Optional.of(connection)
                        : Optional.empty());

        workspace = new SourceAccount(1L, "my-org");

        gitLabConfigs = new HashMap<>();
        gitLabBearerTokens = new HashMap<>();

        // Default: workspace is a GitLab workspace with a token. Tests that need
        // to flip this out (non-GitLab, missing token) override per-test.
        bindGitLabConfig(1L, new GitLabConfig("https://gitlab.com", 42L, null));
        gitLabBearerTokens.put(1L, new BearerToken("glpat-test-token", null));

        // lenient() — each Nested test exercises a different code path, so a shared setUp stub may go
        // unused per test, which strict-stub mode would otherwise reject.
        lenient()
                .when(connectionService.findActiveConfig(anyLong(), eq(IntegrationKind.GITLAB)))
                .thenAnswer(inv -> {
                    long id = inv.getArgument(0);
                    return Optional.ofNullable(gitLabConfigs.get(id));
                });
        lenient()
                .when(connectionService.findActiveBearerToken(anyLong(), eq(IntegrationKind.GITLAB)))
                .thenAnswer(inv -> {
                    long id = inv.getArgument(0);
                    return Optional.ofNullable(gitLabBearerTokens.get(id));
                });
    }

    /** As {@link ProviderResourceRegistrations#completeRegistrations}: every webhook or none, and the displaced ones. */
    private boolean adopt(Map<UUID, Resource> created, UnaryOperator<WebhookSet> update) {
        State before = new State(currentConfig(1L), held);
        boolean current = created.keySet().stream().allMatch(id -> before.equals(registrations.get(id)));
        if (current) {
            WebhookSet after = update.apply(held);
            assertThat(resources(after)).containsAll(created.values());
            released.addAll(without(held, after));
            if (!Objects.equals(held.registration(), after.registration())) problems.removeAll(DELIVERY_PROBLEMS);
            held = after;
        } else {
            released.addAll(created.values());
        }
        created.keySet().forEach(registrations::remove);
        return current;
    }

    /** As the real registrations: only a caller that read the webhooks which the connection holds now can change them. */
    private void requireHeld(WebhookSet read) {
        if (!read.equals(held)) {
            throw new ObjectOptimisticLockingFailureException(Connection.class, CONNECTION_ID);
        }
    }

    private void requireProviderChanges() {
        if (!installation.providerChangesAllowed()) throw new PublicAddressNotConfirmedException();
    }

    private List<Resource> resources(WebhookSet set) {
        var config = currentConfig(1L);
        return set.hooks().stream()
                .map(hook -> new GitLabHeldResources().hook(config, set, hook))
                .toList();
    }

    private List<Resource> without(WebhookSet set, WebhookSet excluded) {
        var identities = resources(excluded).stream().map(Resource::identity).collect(Collectors.toSet());
        return resources(set).stream()
                .filter(resource -> !identities.contains(resource.identity()))
                .toList();
    }

    private static WebClientResponseException answer(HttpStatus status) {
        return WebClientResponseException.create(
                status.value(), status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
    }

    @Test
    void shouldRegisterOnlyWithARoutingSecret() {
        when(webhookClientProvider.getIfAvailable()).thenReturn(webhookClient);

        assertThat(webhookService.isRegistrationEnabled()).isTrue();
        assertThat(service(credential(null, null)).isRegistrationEnabled()).isFalse();
    }

    @Test
    void shouldOfferNoRegistrationWhileTheServerMayChangeNothingAtAProvider() {
        when(webhookClientProvider.getIfAvailable()).thenReturn(webhookClient);
        installation.hold();

        assertThat(webhookService.isRegistrationEnabled()).isFalse();
    }

    private void bindGitLabConfig(long workspaceId, GitLabConfig cfg) {
        gitLabConfigs.put(workspaceId, cfg);
    }

    private GitLabConfig currentConfig(long workspaceId) {
        GitLabConfig config = gitLabConfigs.get(workspaceId);
        assertNotNull(config);
        return config;
    }

    @Test
    void shouldMissTheHooksOnlyOfAnActiveConnectionThatStoresNone() {
        assertThat(webhookService.hasMissingHooks(1L)).isTrue();

        held = groupHook(99L, "hash");
        assertThat(webhookService.hasMissingHooks(1L)).isFalse();

        held = WebhookSet.NONE;
        gitLabConfigs.clear();
        assertThat(webhookService.hasMissingHooks(1L)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = ConnectionProblemType.class,
            names = {"WEBHOOK_AT_OTHER_ADDRESS", "CREDENTIAL_REFUSED"})
    void shouldLeaveMissingHooksToTheHealthCheckWhileAskingAgainChangesNothing(ConnectionProblemType known) {
        problems.add(known);
        // Another problem does not hide the known one.
        problems.add(ConnectionProblemType.CREDENTIAL_EXPIRING);
        assertThat(webhookService.hasMissingHooks(1L)).isFalse();

        problems.remove(known);
        assertThat(webhookService.hasMissingHooks(1L)).isTrue();
    }

    @Test
    void shouldLeaveMissingHooksToTheHealthCheckWhileTheCredentialCannotBeRead() {
        when(connection.getCredentialsReencryptionFailedAt()).thenReturn(Instant.EPOCH);

        assertThat(webhookService.hasMissingHooks(1L)).isFalse();
    }

    @Nested
    class RegisterWebhook {

        @BeforeEach
        void setUp() {
            fakeGroupHooks();
        }

        @Test
        void shouldSkipForNonGitLab() {
            gitLabConfigs.remove(1L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.NOT_GITLAB);
        }

        @Test
        void shouldSkipWhenClientUnavailable() {
            when(webhookClientProvider.getIfAvailable()).thenReturn(null);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.CLIENT_UNAVAILABLE);
        }

        @Test
        void shouldRegisterTheConnectionHookWithItsOwnCredential() {
            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(registered).singleElement().satisfies(config -> {
                var route = proven(webhookSecretToken, config);
                assertThat(route.groupId()).isEqualTo(42L);
                assertThat(route.projectId()).isNull();
                assertThat(route.registration()).isEqualTo(held.registration());
                assertThat(route.hook()).isEqualTo(held.single().orElseThrow().id());
            });
            assertThat(groupHookId()).isEqualTo(result.webhookId());
        }

        @Test
        void shouldRegisterItsOwnHookRatherThanAdoptAnUnrecordedOne() {
            hooks.add(new WebhookInfo(77L, connectionUrl(webhookSecretToken)));
            hooks.add(new WebhookInfo(78L, API_ORIGIN + "/webhooks/gitlab"));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(100L);
            assertThat(registered).hasSize(1);
        }

        @Test
        void shouldRecordTheOwnershipOfAReleaseCandidateHookBeforeItIsReplaced() {
            // The key that registered the webhook is the current one, or the previous one after a rotation.
            for (GitLabWebhookSecretToken accepting : List.of(webhookSecretToken, credential(NEXT_KEY, KEY))) {
                hooks.clear();
                released.clear();
                clearInvocations(operations);
                String url = releaseCandidateUrl(KEY, ROUTE);
                storeHookWithoutOwnership(99L, url);

                GitLabWebhookRegistrationResult result = service(accepting).registerWebhook(workspace);

                assertThat(result.registered()).isTrue();
                InOrder order = inOrder(operations, webhookClient);
                order.verify(operations)
                        .recordOwnership(
                                eq(1L),
                                eq(CONNECTION_ID),
                                any(),
                                eq(HOOK),
                                eq(ProviderResourceAdapter.fingerprint(url)));
                order.verify(webhookClient).registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class));
                order.verify(operations).completeRegistration(eq(1L), eq(CONNECTION_ID), any(), any(), any());
                assertThat(released).singleElement().satisfies(resource -> {
                    assertThat(resource.resourceId()).isEqualTo("99");
                    assertThat(resource.ownershipHash()).isEqualTo(ProviderResourceAdapter.fingerprint(url));
                });
                assertThat(groupHookId()).isEqualTo(result.webhookId());
                assertThat(held.registration()).isNotEqualTo(REGISTRATION);
                assertThat(held.single())
                        .hasValueSatisfying(hook -> assertThat(hook.id()).isNotEqualTo(HOOK));
            }
        }

        @Test
        void shouldRecordTheOwnershipOfAReleaseCandidateHookAtTheOldAddressAfterTheConfirmedMove() {
            String url = releaseCandidateUrl(KEY, ROUTE).replace(API_ORIGIN, OLD_ORIGIN);
            storeHookWithoutOwnership(99L, url);
            installation.confirmMove();

            webhookService.registerWebhook(workspace);

            assertThat(released).singleElement().satisfies(resource -> {
                assertThat(resource.resourceId()).isEqualTo("99");
                assertThat(resource.ownershipHash()).isEqualTo(ProviderResourceAdapter.fingerprint(url));
            });
        }

        @Test
        void shouldKeepAReleaseCandidateHookWithItsOwnershipWhenItsReplacementFails() {
            String url = releaseCandidateUrl(KEY, ROUTE);
            storeHookWithoutOwnership(99L, url);
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(HttpStatus.BAD_GATEWAY));

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(held).isEqualTo(groupHook(99L, ProviderResourceAdapter.fingerprint(url)));
            assertThat(released).isEmpty();
            assertThat(registrations).as("left to discovery").hasSize(1);
        }

        /** The answer to a revoked token comes before any fallback, also for a webhook without recorded ownership. */
        @Test
        void shouldKeepAReleaseCandidateHookWhenGitLabRefusesTheToken() {
            storeHookWithoutOwnership(8944L, releaseCandidateUrl(KEY, ROUTE));
            doThrow(answer(HttpStatus.UNAUTHORIZED)).when(webhookClient).getGroupWebhook(1L, 42L, 8944L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PERMISSION_DENIED);
            assertThat(held).isEqualTo(groupHook(8944L, null));
            assertThat(released).isEmpty();
            assertThat(registrations).isEmpty();
            verify(webhookClient, never()).listGroupWebhooks(anyLong(), anyLong());
        }

        @Test
        void shouldLeaveTheStoredHookAloneWhenItsOwnershipIsRecorded() {
            storeHook(99L, connectionUrl(webhookSecretToken));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(99L);
            assertThat(registered).isEmpty();
            verify(operations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
        }

        @Test
        void shouldNotRecordTheOwnershipOfAHookThatDoesNotPostToExactlyTheReleaseCandidateRoute() {
            String url = releaseCandidateUrl(KEY, ROUTE);
            String prefix = url.substring(0, url.lastIndexOf('/') + 1);
            List<String> foreign = new ArrayList<>(List.of(
                    url + "?hephaestus_resource=unrecorded",
                    url + "/",
                    url + "x",
                    prefix + "changed-by-an-operator",
                    prefix,
                    // The credential of a webhook with its own identity proves nothing about a webhook without one.
                    connectionUrl(webhookSecretToken),
                    "https://elsewhere.example" + URI.create(url).getRawPath(),
                    API_ORIGIN + "/webhooks/gitlab/connections/" + (CONNECTION_ID + 1) + "/"
                            + releaseCandidateRoute(KEY, ROUTE)));
            for (var other : List.of(
                    owner(CONNECTION_ID + 1, 1L, "https://gitlab.com", 42L, "my-org"),
                    owner(CONNECTION_ID, 2L, "https://gitlab.com", 42L, "my-org"),
                    owner(CONNECTION_ID, 1L, "https://gitlab.example.com", 42L, "my-org"),
                    owner(CONNECTION_ID, 1L, "https://gitlab.com", 43L, "my-org"),
                    owner(CONNECTION_ID, 1L, "https://gitlab.com", 42L, "my-old-org"))) {
                foreign.add(releaseCandidateUrl(KEY, other));
            }
            for (GitLabWebhookSecretToken accepting : List.of(webhookSecretToken, credential(NEXT_KEY, KEY))) {
                for (String unowned : foreign) {
                    hooks.clear();
                    released.clear();
                    storeHookWithoutOwnership(99L, unowned);

                    service(accepting).registerWebhook(workspace);

                    verify(operations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
                    // Without its ownership, a removal waits for an instance admin.
                    assertThat(released)
                            .as(unowned)
                            .allSatisfy(resource ->
                                    assertThat(resource.ownershipHash()).isNull());
                }
            }
        }

        @Test
        void shouldNotRecordTheOwnershipOfAHookThatGitLabDoesNotShow() {
            storeHookWithoutOwnership(99L, releaseCandidateUrl(KEY, ROUTE));
            hooks.clear();

            webhookService.registerWebhook(workspace);

            verify(operations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
        }

        @Test
        void shouldNotRecordTheOwnershipOfAHookUnderAKeyThisServerDoesNotAccept() {
            storeHookWithoutOwnership(99L, releaseCandidateUrl(NEXT_KEY, ROUTE));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            verify(operations, never()).recordOwnership(anyLong(), anyLong(), any(), any(), any());
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.ROUTING_KEY_UNKNOWN);
            assertThat(registered).isEmpty();
            assertThat(released).isEmpty();
        }

        @Test
        void shouldRegisterBesideTheSharedLegacyHookWithoutTouchingIt() {
            storeHook(99L, API_ORIGIN + "/webhooks/gitlab");

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(100L);
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(registered).noneMatch(config -> config.url().equals(API_ORIGIN + "/webhooks/gitlab"));
        }

        @Test
        void shouldReRegisterWhenTheStoredHookWasDeleted() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            hooks.clear();

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(100L);
        }

        @Test
        void shouldRetireOwnPreviousKeyHookOnlyAfterTheNewOneIsRecorded() {
            GitLabWebhookSecretToken rotating = credential(NEXT_KEY, KEY);
            storeHook(99L, connectionUrl(webhookSecretToken));

            GitLabWebhookRegistrationResult result = service(rotating).registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(released).extracting(Resource::resourceId).containsExactly("99");
            verify(operations)
                    .beginRegistration(
                            eq(1L),
                            eq(CONNECTION_ID),
                            eq(LIFECYCLE_GENERATION),
                            eq(CREDENTIALS_GENERATION),
                            any(),
                            any());
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"REQUEST_TIMEOUT", "CONFLICT", "INTERNAL_SERVER_ERROR", "BAD_GATEWAY", "GATEWAY_TIMEOUT"})
        void shouldKeepTheStoredHookAndLeaveTheRegistrationToDiscoveryWhenTheOutcomeIsUnknown(HttpStatus status) {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(status));

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.API_ERROR);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            assertThat(registrations).hasSize(1);
        }

        @Test
        void shouldKeepTheStoredHookWhenTheRegistrationTimesOut() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(new IllegalStateException("Timeout on blocking read"));
            var rotated = service(credential(NEXT_KEY, KEY));

            assertThatThrownBy(() -> rotated.registerWebhook(workspace)).isInstanceOf(IllegalStateException.class);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            assertThat(registrations).hasSize(1);
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"BAD_REQUEST", "UNAUTHORIZED", "FORBIDDEN", "NOT_FOUND", "UNPROCESSABLE_CONTENT"})
        void shouldKeepTheStoredHookAndCloseTheRegistrationWhenGitLabRefusesIt(HttpStatus status) {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(status));

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldKeepTheStoredHookAndCloseTheRegistrationWhenGitLabLimitsIt() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(new ProviderReply.ThrottleException(Instant.EPOCH));

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result)
                    .isEqualTo(GitLabWebhookRegistrationResult.failed(
                            GitLabWebhookRegistrationResult.Reason.API_ERROR, 429));
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldKeepTheStoredHookAndCloseTheRegistrationWhenNothingWasSent() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(new GitLabWebhookClient.NotSentException(new IllegalStateException("no credential")));
            var rotated = service(credential(NEXT_KEY, KEY));

            assertThatThrownBy(() -> rotated.registerWebhook(workspace))
                    .isInstanceOf(GitLabWebhookClient.NotSentException.class);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldSendNothingWhenTheConnectionChangedBeforeTheRegistration() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            doThrow(new ObjectOptimisticLockingFailureException(Connection.class, CONNECTION_ID))
                    .when(operations)
                    .beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), any());
        }

        @Test
        void shouldReplaceItsOwnHookWhenTheConnectedGroupWasRenamed() {
            storeHook(99L, connectionUrl(webhookSecretToken, route("my-old-org")));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
        }

        @Test
        void shouldLeaveAHookOfANewerKeyToTheServerThatHoldsIt() {
            GitLabWebhookSecretToken newer = credential(NEXT_KEY, KEY);
            storeHook(99L, connectionUrl(newer));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.ROUTING_KEY_UNKNOWN);
            assertThat(registered).isEmpty();
            assertThat(hooks).extracting(WebhookInfo::id).containsExactly(99L);
            assertThat(groupHookId()).isEqualTo(99L);
        }

        @Test
        void shouldNotRecordItsHookOverOneAConcurrentRegistrationRecordedFirst() {
            storeHook(99L, API_ORIGIN + "/webhooks/gitlab");
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        WebhookConfig config = inv.getArgument(2);
                        // A registration under a newer key recorded its webhook while this one was creating its own.
                        storeHook(555L, connectionUrl(credential(NEXT_KEY, KEY)));
                        WebhookInfo hook = new WebhookInfo(nextHookId++, config.url());
                        hooks.add(hook);
                        return hook;
                    });

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(groupHookId()).isEqualTo(555L);
            // Only the webhook that this registration created is removed.
            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
        }

        @Test
        void shouldKeepTheHookAConcurrentRegistrationRecordedWhenItsOwnRecordLoses() {
            storeHook(99L, API_ORIGIN + "/webhooks/gitlab");
            // doAnswer, because the shared stub cannot answer the null arguments of a `when` call.
            doAnswer(inv -> {
                        // The other registration recorded its webhook first; this write conflicts.
                        held = groupHook(100L, "newer-hash");
                        throw new ObjectOptimisticLockingFailureException(Connection.class, 1L);
                    })
                    .when(operations)
                    .completeRegistration(eq(1L), eq(CONNECTION_ID), any(), any(), any());

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
        }

        @Test
        void shouldRecordOneReturnedHookWithoutBlindDuplicateDeletion() {
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        WebhookConfig config = inv.getArgument(2);
                        registered.add(config);
                        // GitLab handled the request twice.
                        hooks.add(new WebhookInfo(100L, config.url()));
                        hooks.add(new WebhookInfo(101L, config.url()));
                        return new WebhookInfo(101L, config.url());
                    });

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(100L);
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(100L, 101L);
        }

        @Test
        void shouldSkipWithoutRoutingKey() {
            GitLabWebhookRegistrationResult result =
                    service(credential(null, null)).registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.ROUTING_SECRET_MISSING);
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.ROUTING_SECRET_MISSING);
            assertThat(registered).isEmpty();
        }

        @Test
        void shouldReportRegistrationStatusWithoutLoggingTheProviderBody() {
            when(webhookClientProvider.getIfAvailable()).thenReturn(webhookClient);
            when(webhookClient.listGroupWebhooks(1L, 42L)).thenReturn(List.of());
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(WebClientResponseException.create(
                            500,
                            "Server Error",
                            HttpHeaders.EMPTY,
                            "private-response-body with private-webhook-secret".getBytes(StandardCharsets.UTF_8),
                            StandardCharsets.UTF_8));
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabWebhookService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);
                assertThat(result.registered()).isFalse();
                assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.API_ERROR);
                assertThat(result.httpStatus()).isEqualTo(500);
                var failures = appender.list.stream()
                        .filter(event -> event.getLevel() == Level.WARN)
                        .toList();
                assertThat(failures).hasSize(1);
                ILoggingEvent event = failures.getFirst();
                assertThat(event.getKeyValuePairs()).isNotNull();
                var fields = event.getKeyValuePairs().stream()
                        .collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
                assertThat(fields)
                        .containsExactlyInAnyOrderEntriesOf(Map.of(
                                "event.name",
                                "integration.webhook.registration.failed",
                                "integration.kind",
                                IntegrationKind.GITLAB,
                                "workspace.id",
                                1L,
                                "http.response.status_code",
                                500));
                assertThat(event.getFormattedMessage()).isEqualTo("GitLab webhook registration failed");
                assertThat(event.getArgumentArray()).isNullOrEmpty();
                assertThat(event.getThrowableProxy()).isNull();
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"BAD_REQUEST", "FORBIDDEN", "NOT_FOUND", "UNPROCESSABLE_CONTENT"})
        void shouldShowThatGitLabRefusesTheWebhookWhenItRejectsTheCreation(HttpStatus refusal) {
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(refusal));

            webhookService.registerWebhook(workspace);

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();
        }

        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"UNAUTHORIZED", "TOO_MANY_REQUESTS", "BAD_GATEWAY"})
        void shouldNotClaimARefusedWebhookWhenTheTokenOrTheTimeIsTheCause(HttpStatus answer) {
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(answer));

            webhookService.registerWebhook(workspace);

            assertThat(problems).isEmpty();
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
        }

        @Test
        void shouldNotClaimARefusedWebhookWhileTheEarlierOneStays() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(HttpStatus.UNPROCESSABLE_CONTENT));

            service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldReturnFailedOn403() {
            when(webhookClientProvider.getIfAvailable()).thenReturn(webhookClient);
            when(webhookClient.listGroupWebhooks(1L, 42L)).thenReturn(List.of());
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(WebClientResponseException.create(
                            403, "Forbidden", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));

            workspace = new SourceAccount(1L, "private-account-login-canary");
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabWebhookService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

                assertThat(result.registered()).isFalse();
                assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PERMISSION_DENIED);
                assertThat(result.httpStatus()).isEqualTo(403);
                assertThat(appender.list)
                        .anySatisfy(
                                event -> assertThat(event.getKeyValuePairs()).anySatisfy(pair -> {
                                    assertThat(pair.key).isEqualTo("http.response.status_code");
                                    assertThat(pair.value).isEqualTo(403);
                                }))
                        .allSatisfy(event -> assertThat(ShippedLogEncoder.encode(event))
                                .doesNotContain("private-account-login-canary"));
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }

        @Test
        void shouldSkipWithoutRoutingCredentials() {
            WebhookRoutingProperties unconfigured = new WebhookRoutingProperties(null, null);

            GitLabWebhookRegistrationResult result =
                    service(new GitLabWebhookSecretToken(unconfigured)).registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.ROUTING_SECRET_MISSING);
        }
    }

    @Nested
    class CheckWebhookHealth {

        @BeforeEach
        void bindActiveHookedWorkspace() {
            fakeGroupHooks();
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
        }

        @Test
        void shouldReportARegistrationRefusalWithoutTheAccountLogin() {
            workspace = new SourceAccount(1L, "private-account-login-canary");
            held = groupHook(99L, "hash");
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(WebClientResponseException.create(
                            403, "Forbidden", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabWebhookService.class);
            var appender = new ListAppender<ILoggingEvent>();
            appender.start();
            logger.addAppender(appender);
            try {
                webhookService.checkWebhookHealth();

                assertThat(appender.list)
                        .anySatisfy(event ->
                                assertThat(event.getFormattedMessage()).isEqualTo("GitLab webhook registration failed"))
                        .allSatisfy(event -> assertThat(ShippedLogEncoder.encode(event))
                                .doesNotContain("private-account-login-canary"));
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }

        @Test
        void shouldKeepTheFailureOnAnUnreadableCheckAndClearItAfterDelivery() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));
            when(webhookClient.latestDelivery(1L, HookParent.GROUP, 42L, 99L))
                    .thenReturn(Delivery.CONNECTION_ERROR)
                    .thenThrow(new IllegalStateException("history unavailable"))
                    .thenReturn(Delivery.SUCCESS);

            webhookService.checkWebhookHealth();
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
            assertThat(meters.get("gitlab.webhook.delivery.failures").counter().count())
                    .isEqualTo(1);
            webhookService.checkWebhookHealth();
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
            webhookService.checkWebhookHealth();
            assertThat(problems).isEmpty();
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), any());
        }

        /** A server can stop after it stored the webhook and before it reported the end of the refusal. */
        @Test
        void shouldEndARefusalWhenTheConnectionHasAHook() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));
            problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            when(webhookClient.latestDelivery(1L, HookParent.GROUP, 42L, 99L)).thenReturn(Delivery.SUCCESS);

            webhookService.checkWebhookHealth();

            assertThat(problems).isEmpty();
        }

        @Test
        void shouldIgnoreAnObservationWhenTheHookWasReplacedDuringTheRead() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));
            when(webhookClient.latestDelivery(1L, HookParent.GROUP, 42L, 99L)).thenAnswer(call -> {
                held = groupHook(100L, "newer-hash");
                return Delivery.HTTP_ERROR;
            });
            webhookService.checkWebhookHealth();
            assertThat(problems).isEmpty();
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void leavesExecutableWebhookUntouched() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));

            webhookService.checkWebhookHealth();

            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), any());
            assertThat(groupHookId()).isEqualTo(99L);
        }

        @Test
        void shouldKeepAStoredHookAtAPreviousPathOnTheSameOrigin() {
            String canonical = connectionUrl(webhookSecretToken);
            String previous = API_ORIGIN + "/hooks" + URI.create(canonical).getRawPath();
            storeHook(new WebhookInfo(99L, previous, "executable"));

            webhookService.checkWebhookHealth();

            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(registered.getFirst().url()).startsWith(CONNECTION_URL);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void reRegistersAutoDisabledWebhook() {
            // GitLab kept the webhook row but flipped it to alert_status=disabled — an existence check
            // alone would pass forever, so this is the invisible-failure the health check must heal.
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "disabled"));

            webhookService.checkWebhookHealth();

            // A fresh webhook is registered and its id persisted; only that captures the disabled webhook's removal.
            assertThat(released).extracting(Resource::resourceId).containsExactly("99");
            verify(webhookClient).registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class));
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void shouldReplaceAGroupHookOfAnEarlierVersionThatHasNoIdentity() {
            // An earlier version marked the URL and recorded its hash. The receiver refuses that webhook's token.
            String url = releaseCandidateUrl(KEY, ROUTE) + "?hephaestus_resource=" + UUID.randomUUID();
            storeHook(new WebhookInfo(99L, url, "executable"));

            webhookService.checkWebhookHealth();

            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(proven(webhookSecretToken, registered.getFirst()).registration())
                    .isEqualTo(held.registration());
            assertThat(released).singleElement().satisfies(resource -> {
                assertThat(resource.resourceId()).isEqualTo("99");
                assertThat(resource.ownershipHash()).isEqualTo(ProviderResourceAdapter.fingerprint(url));
            });
        }

        @Test
        void shouldKeepAGroupHookOfAnEarlierVersionWhenGitLabDoesNotReplaceIt() {
            String url = releaseCandidateUrl(KEY, ROUTE) + "?hephaestus_resource=" + UUID.randomUUID();
            storeHook(new WebhookInfo(99L, url, "executable"));
            WebhookSet before = held;
            when(webhookClient.registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class)))
                    .thenThrow(answer(HttpStatus.BAD_GATEWAY));

            webhookService.checkWebhookHealth();

            assertThat(held).isEqualTo(before);
            assertThat(released).isEmpty();
        }

        @Test
        void shouldReplaceADisabledHookOnlyAfterTheServerMayChangeSomethingAtAProvider() {
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "disabled"));
            WebhookSet before = held;
            installation.hold();

            webhookService.checkWebhookHealth();

            assertThat(webhookService.registerWebhook(workspace).reason())
                    .isEqualTo(GitLabWebhookRegistrationResult.Reason.PUBLIC_ADDRESS_NOT_CONFIRMED);
            verifyNoInteractions(problem);
            assertThat(registered).isEmpty();
            assertThat(released).isEmpty();
            assertThat(held).isEqualTo(before);

            installation.confirmMove();
            webhookService.checkWebhookHealth();

            assertThat(registered).hasSize(1);
            assertThat(released).extracting(Resource::resourceId).containsExactly("99");
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void leavesADisabledSharedLegacyHookInPlace() {
            storeHook(new WebhookInfo(99L, API_ORIGIN + "/webhooks/gitlab", "disabled"));

            webhookService.checkWebhookHealth();

            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void replacesAnEnabledStoredHookOnTheRemovedSharedEndpoint() {
            // A workspace whose stored id is a webhook on /webhooks/gitlab gets refusals for every delivery while
            // GitLab
            // still reports the webhook as executable. Its own connection webhook is registered; the foreign one stays.
            storeHook(new WebhookInfo(99L, API_ORIGIN + "/webhooks/gitlab", "executable"));

            webhookService.checkWebhookHealth();

            verify(webhookClient).registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class));
            assertThat(hooks).extracting(WebhookInfo::id).containsExactlyInAnyOrder(99L, 100L);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        /** A restored copy of the database holds the webhook and the token of the installation that it was copied from. */
        @ParameterizedTest
        @ValueSource(
                strings = {
                    "https://original.example.com%s",
                    "http://app.example.com%s",
                    "https://app.example.com:8443%s",
                    "not a url %s"
                })
        void shouldLeaveAGroupHookAtAnotherPublicAddressUntilItIsDeletedAtGitLab(String address) {
            String path = URI.create(connectionUrl(webhookSecretToken)).getRawPath();
            storeHook(new WebhookInfo(99L, address.formatted(path), "disabled"));
            WebhookSet before = held;

            webhookService.checkWebhookHealth();
            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.OTHER_PUBLIC_ADDRESS);
            assertThat(held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(released).isEmpty();
            verify(operations, never()).beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            // The way out after a real move: an admin deletes the old webhook at GitLab.
            hooks.clear();
            webhookService.checkWebhookHealth();

            assertThat(registered)
                    .singleElement()
                    .satisfies(config -> assertThat(config.url()).startsWith(CONNECTION_URL));
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(problems).isEmpty();
        }

        private String oldUrl() {
            return connectionUrl(webhookSecretToken).replace(API_ORIGIN, OLD_ORIGIN);
        }

        @Test
        void shouldReplaceTheHookAtTheOldAddressOnlyAfterTheMoveIsConfirmedAndAllowed() {
            installation.belongTo(OLD_ORIGIN);
            storeHook(new WebhookInfo(99L, oldUrl(), "executable"));
            WebhookSet before = held;

            webhookService.checkWebhookHealth();
            installation.confirmMove();
            installation.hold();
            webhookService.checkWebhookHealth();

            assertThat(held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(released).isEmpty();
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            installation.confirmMove();
            webhookService.checkWebhookHealth();

            assertThat(registered)
                    .singleElement()
                    .satisfies(config -> assertThat(config.url()).startsWith(CONNECTION_URL));
            assertThat(groupHookId()).isEqualTo(100L);
            assertThat(released).extracting(Resource::resourceId).containsExactly("99");
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldStoreThisAddressAndGoOnWhenTheFirstHookOfAnUndecidedInstallationPostsHere() {
            installation.becomeUndecided();
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "disabled"));

            webhookService.checkWebhookHealth();

            assertThat(installation.storedAddress()).isEqualTo(API_ORIGIN);
            assertThat(registered).hasSize(1);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void shouldStoreTheOtherAddressAndSendNothingWhenTheFirstHookOfAnUndecidedInstallationPostsThere() {
            installation.becomeUndecided();
            storeHook(new WebhookInfo(99L, oldUrl(), "disabled"));
            WebhookSet before = held;

            webhookService.checkWebhookHealth();

            assertThat(installation.storedAddress()).isEqualTo(OLD_ORIGIN);
            assertThat(held).isEqualTo(before);
            assertThat(registered).isEmpty();
            assertThat(released).isEmpty();
        }

        @Test
        void shouldDecideNothingAndSendNothingWhenGitLabNoLongerHasTheHookOfAnUndecidedInstallation() {
            installation.becomeUndecided();
            storeHook(99L, connectionUrl(webhookSecretToken));
            hooks.clear();
            WebhookSet before = held;

            webhookService.checkWebhookHealth();

            assertThat(installation.storedAddress()).isNull();
            assertThat(held).isEqualTo(before);
            assertThat(registered).isEmpty();
            verifyNoInteractions(problem);

            installation.confirmMove();
            webhookService.checkWebhookHealth();

            assertThat(registered).hasSize(1);
        }

        @Test
        void shouldClearTheProblemWhenTheHookPostsToThisAddressAgain() {
            problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
            storeHook(new WebhookInfo(99L, connectionUrl(webhookSecretToken), "executable"));

            webhookService.checkWebhookHealth();

            assertThat(problems).isEmpty();
            assertThat(registered).isEmpty();
        }

        @Test
        void shouldRegisterAMissingHook() {
            webhookService.checkWebhookHealth();

            assertThat(registered).hasSize(1);
            assertThat(groupHookId()).isEqualTo(100L);
        }

        @Test
        void reRegistersExternallyDeletedWebhook() {
            storeHook(99L, connectionUrl(webhookSecretToken));
            hooks.clear();

            webhookService.checkWebhookHealth();

            // Nothing to delete for a row that's already gone; a fresh webhook is registered.
            verify(webhookClient).registerGroupWebhook(eq(1L), eq(42L), any(WebhookConfig.class));
            assertThat(groupHookId()).isEqualTo(100L);
        }
    }

    /**
     * GitLab Community Edition has no group webhook API and answers 404; an unlicensed instance, or a token without the
     * Owner role, answers 403. Either way the connection keeps one webhook on each monitored project.
     */
    @Nested
    class ProjectHooks {

        private final Map<Long, List<WebhookInfo>> projectHooks = new HashMap<>();
        private final List<Long> registeredOn = new ArrayList<>();
        private final Set<Long> refusing = new HashSet<>();
        private final Set<Long> monitored = new HashSet<>();

        @BeforeEach
        void setUp() {
            lenient().when(webhookClientProvider.getIfAvailable()).thenReturn(webhookClient);
            refuseGroupHooks(HttpStatus.NOT_FOUND);
            lenient().when(monitors.monitoredNativeIds(1L)).thenAnswer(inv -> Set.copyOf(monitored));
            lenient().when(webhookClient.listProjectWebhooks(eq(1L), anyLong())).thenAnswer(inv -> {
                long project = inv.getArgument(1);
                if (refusing.contains(project)) throw answer(HttpStatus.FORBIDDEN);
                return List.copyOf(projectHooks.getOrDefault(project, List.of()));
            });
            lenient()
                    .when(webhookClient.getProjectWebhook(eq(1L), anyLong(), anyLong()))
                    .thenAnswer(inv -> projectHooks.getOrDefault((long) inv.getArgument(1), List.of()).stream()
                            .filter(hook -> hook.id() == (long) inv.getArgument(2))
                            .findFirst());
            lenient()
                    .when(webhookClient.registerProjectWebhook(eq(1L), anyLong(), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        long project = inv.getArgument(1);
                        WebhookConfig config = inv.getArgument(2);
                        registered.add(config);
                        registeredOn.add(project);
                        WebhookInfo hook = new WebhookInfo(nextHookId++, config.url());
                        projectHooks
                                .computeIfAbsent(project, ignored -> new ArrayList<>())
                                .add(hook);
                        return hook;
                    });
            lenient()
                    .doAnswer(inv -> {
                        requireHeld(inv.getArgument(4));
                        requireProviderChanges();
                        WebhookSet kept = held.without(inv.<Predicate<WebhookSet.Hook>>getArgument(5));
                        released.addAll(without(held, kept));
                        held = kept;
                        return null;
                    })
                    .when(operations)
                    .releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        private void refuseGroupHooks(HttpStatus status) {
            lenient().doThrow(answer(status)).when(webhookClient).listGroupWebhooks(1L, 42L);
        }

        /** Makes the creation on one project fail; the others still succeed. */
        private void failCreationOn(long projectId, RuntimeException failure) {
            doThrow(failure)
                    .when(webhookClient)
                    .registerProjectWebhook(eq(1L), eq(projectId), any(WebhookConfig.class));
        }

        /** A group webhook that GitLab no longer has, because the instance left the tier that offers it. */
        private void storeLostGroupHook() {
            held = groupHook(99L, "group-hash");
            lenient().when(webhookClient.getGroupWebhook(1L, 42L, 99L)).thenReturn(Optional.empty());
        }

        private void monitor(long... projectIds) {
            monitored.clear();
            for (long projectId : projectIds) {
                monitored.add(projectId);
            }
        }

        private Map<Long, Long> storedHooks() {
            return held.projectHooks().stream()
                    .collect(Collectors.toMap(
                            hook -> Objects.requireNonNull(hook.projectId()), hook -> Long.valueOf(hook.nativeId())));
        }

        @Test
        void shouldRegisterAHookOnEachMonitoredProjectWhenGitLabHasNoGroupHooks() {
            monitor(7L, 8L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_REGISTERED);
            assertThat(registeredOn).containsExactly(7L, 8L);
            assertThat(registered).hasSize(2);
            for (int i = 0; i < 2; i++) {
                var route = proven(webhookSecretToken, registered.get(i));
                var hook = held.projectHooks().get(i);
                assertThat(route.registration()).isEqualTo(held.registration());
                assertThat(route.hook()).isEqualTo(hook.id());
                assertThat(route.projectId()).isEqualTo(hook.projectId());
            }
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            assertThat(groupHookId()).isNull();
            verify(webhookClient, never()).registerGroupWebhook(anyLong(), anyLong(), any());
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldUseProjectHooksWhenGitLabForbidsGroupHooks() {
            refuseGroupHooks(HttpStatus.FORBIDDEN);
            monitor(7L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(storedHooks()).containsOnlyKeys(7L);
        }

        @Test
        void shouldKeepTheGroupHookPathWhenGitLabListsGroupHooks() {
            fakeGroupHooks();
            monitor(7L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.REGISTERED);
            assertThat(groupHookId()).isEqualTo(result.webhookId());
            assertThat(storedHooks()).isEmpty();
            verify(webhookClient, never()).registerProjectWebhook(anyLong(), anyLong(), any());
        }

        @Test
        void shouldRegisterOnlyANewlyMonitoredProjectAndNotAskForGroupHooksAgain() {
            monitor(7L);
            webhookService.registerWebhook(workspace);
            UUID registration = held.registration();
            monitor(7L, 9L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(registeredOn).containsExactly(7L, 9L);
            assertThat(held.registration()).isEqualTo(registration);
            assertThat(proven(webhookSecretToken, registered.getLast()).registration())
                    .isEqualTo(registration);
            assertThat(storedHooks()).containsOnlyKeys(7L, 9L);
            verify(webhookClient, times(1)).listGroupWebhooks(1L, 42L);
        }

        /** Webhooks that exist and match cost no provider call. */
        @Test
        void shouldCallNoProviderWhenEveryMonitoredProjectAlreadyHasItsHook() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            clearInvocations(webhookClient);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            verifyNoInteractions(webhookClient);
        }

        @Test
        void shouldReleaseTheHookOfAProjectThatIsNoLongerMonitored() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            monitor(8L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(released).singleElement().satisfies(resource -> {
                assertThat(resource.type()).isEqualTo(ResourceType.PROJECT_HOOK);
                assertThat(resource.parentId()).isEqualTo("42/7");
                assertThat(resource.resourceId()).isEqualTo("100");
                assertThat(resource.ownershipHash())
                        .isEqualTo(ProviderResourceAdapter.fingerprint(
                                registered.getFirst().url()));
            });
            assertThat(storedHooks()).containsOnlyKeys(8L);
            assertThat(registeredOn).containsExactly(7L, 8L);
        }

        @Test
        void shouldRecordThatGitLabDeliversNothingWhenItRefusesEveryHook() {
            monitor(7L, 8L);
            refusing.addAll(List.of(7L, 8L));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED);
            assertThat(result.httpStatus()).isEqualTo(403);
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(withoutWebhook).isEmpty();
            // The listing comes first, so a refused project leaves no registration marker to clean up.
            verify(operations, never()).beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
            assertThat(storedHooks()).isEmpty();
        }

        @Test
        void shouldHookTheProjectsGitLabAcceptsWhenItRefusesOthers() {
            monitor(7L, 8L);
            refusing.add(8L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE);
            assertThat(storedHooks()).containsOnlyKeys(7L);
        }

        @Test
        void shouldReportTheProjectsWithoutAWebhookUntilGitLabRefusesNone() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(1L, 2L, 3L, 4L, 5L);
            refusing.addAll(List.of(2L, 4L));

            webhookService.registerWebhook(workspace);

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(withoutWebhook).containsExactlyInAnyOrder(2L, 4L);

            refusing.remove(2L);
            webhookService.checkWebhookHealth();

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(withoutWebhook).containsExactly(4L);

            refusing.clear();
            webhookService.checkWebhookHealth();

            assertThat(storedHooks()).containsOnlyKeys(1L, 2L, 3L, 4L, 5L);
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldEndTheProblemSoonAfterTheRefusingProjectIsNoLongerMonitored() {
            monitor(7L, 8L);
            refusing.add(8L);
            webhookService.registerWebhook(workspace);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();

            monitor(7L);
            // After a restart, no server remembers what GitLab refused.
            var restarted = service(webhookSecretToken);
            assertThat(restarted.hasMissingHooks(1L)).isTrue();
            restarted.registerWebhook(workspace);

            assertThat(problems).isEmpty();
            assertThat(restarted.hasMissingHooks(1L)).isFalse();
        }

        @Test
        void shouldReplaceEveryProjectHookUnderANewRoutingKey() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            GitLabWebhookSecretToken rotated = credential(NEXT_KEY, KEY);

            GitLabWebhookRegistrationResult result = service(rotated).registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(released)
                    .extracting(Resource::parentId, Resource::resourceId)
                    .containsExactlyInAnyOrder(tuple("42/7", "100"), tuple("42/8", "101"));
            assertThat(proven(rotated, registered.getLast()).projectId()).isEqualTo(8L);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 103L));
        }

        @Test
        void shouldReplaceEachProjectHookInItsOwnStepWithinTheRegistration() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            UUID registration = held.registration();
            clearInvocations(operations);

            service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(held.registration()).isEqualTo(registration);
            verify(operations, times(2)).completeRegistration(eq(1L), eq(CONNECTION_ID), any(), any(), any());
            verify(operations, never()).completeRegistrations(anyLong(), anyLong(), any(), any());
            verify(operations, never()).releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        @Test
        void shouldKeepTheHookOfAProjectThatGitLabRefusesAndReplaceTheOthers() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            refusing.add(8L);

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE);
            assertThat(result.httpStatus()).isEqualTo(403);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
            assertThat(registeredOn).containsExactly(7L, 8L, 7L);
            // The project keeps a webhook that delivers.
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldReplaceTheSetWithoutANewProjectThatGitLabRefuses() {
            monitor(7L);
            webhookService.registerWebhook(workspace);
            monitor(7L, 8L);
            refusing.add(8L);

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 101L));
            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
        }

        @Test
        void shouldKeepTheHookOfAProjectWhenItsReplacementHasAnUnknownOutcome() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            failCreationOn(8L, new IllegalStateException("Timeout on blocking read"));
            var rotated = service(credential(NEXT_KEY, KEY));

            assertThatThrownBy(() -> rotated.registerWebhook(workspace)).hasMessage("Timeout on blocking read");

            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
            // The new webhook of project 8 can exist, so its registration stays open for discovery.
            assertThat(registrations).hasSize(1);
        }

        @Test
        void shouldKeepTheHookOfAProjectAndCloseTheRegistrationWhenGitLabRefusesItsCreation() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            failCreationOn(8L, answer(HttpStatus.FORBIDDEN));

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldRemoveOnlyTheNewHookWhenTheConnectionChangesDuringItsCreation() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            when(webhookClient.registerProjectWebhook(eq(1L), eq(8L), any(WebhookConfig.class)))
                    .thenAnswer(inv -> {
                        bindGitLabConfig(
                                1L,
                                currentConfig(1L)
                                        .withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH)));
                        var hook = new WebhookInfo(
                                nextHookId++,
                                inv.getArgument(2, WebhookConfig.class).url());
                        projectHooks
                                .computeIfAbsent(8L, ignored -> new ArrayList<>())
                                .add(hook);
                        return hook;
                    });

            GitLabWebhookRegistrationResult result =
                    service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
            assertThat(released).extracting(Resource::resourceId).containsExactlyInAnyOrder("100", "103");
        }

        @Test
        void shouldReleaseAnUnmonitoredProjectEvenWhenTheReplacementOfTheOthersFails() {
            monitor(7L, 8L, 9L);
            webhookService.registerWebhook(workspace);
            monitor(7L, 8L);
            refusing.add(8L);

            service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            assertThat(released).extracting(Resource::parentId).containsExactly("42/9", "42/7");
            assertThat(storedHooks()).containsOnlyKeys(7L, 8L);
        }

        @Test
        void shouldRetireAGroupHookOnlyWithTheAdoptionOfTheProjectHooks() {
            storeLostGroupHook();
            monitor(7L, 8L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isTrue();
            assertThat(groupHookId()).isNull();
            assertThat(storedHooks()).containsOnlyKeys(7L, 8L);
            assertThat(released)
                    .extracting(Resource::type, Resource::resourceId)
                    .containsExactly(tuple(ResourceType.GROUP_HOOK, "99"));
            verify(operations, never()).releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        @Test
        void shouldKeepAGroupHookAndCreateNothingWhenGitLabRefusesOneOfTheProjectsItServes() {
            storeLostGroupHook();
            WebhookSet stored = held;
            monitor(7L, 8L);
            refusing.add(8L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.GROUP_HOOK_KEPT);
            assertThat(result.httpStatus()).isEqualTo(403);
            assertThat(held).isEqualTo(stored);
            assertThat(registeredOn).isEmpty();
            assertThat(released).isEmpty();
            // The group webhook can still serve both projects, or neither.
            assertThat(problems).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(longs = {7, 8})
        void shouldKeepAGroupHookAndRemoveOnlyTheNewHooksWhenGitLabRefusesOneCreation(long refused) {
            storeLostGroupHook();
            WebhookSet stored = held;
            monitor(7L, 8L);
            failCreationOn(refused, answer(HttpStatus.FORBIDDEN));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.GROUP_HOOK_KEPT);
            assertThat(problems).isEmpty();
            assertThat(held).isEqualTo(stored);
            assertThat(released)
                    .extracting(Resource::type, Resource::resourceId)
                    .containsExactly(tuple(ResourceType.PROJECT_HOOK, "100"));
            assertThat(registrations).isEmpty();
        }

        @Test
        void shouldNotReportDeliveriesAsRestoredWhileAGroupHookIsHidden() {
            problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            storeLostGroupHook();
            monitor(7L, 8L);
            refusing.add(8L);

            webhookService.registerWebhook(workspace);

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        }

        @Test
        void shouldRegisterNothingMoreWhenAnotherReconcileChangedTheHooks() {
            monitor(7L);
            webhookService.registerWebhook(workspace);
            WebhookSet newer = held.withProjectHook(
                    Objects.requireNonNull(held.registration()),
                    new WebhookSet.Hook(UUID.randomUUID(), 8L, "77", "hash"));
            monitor(7L, 9L);
            when(webhookClient.listProjectWebhooks(1L, 9L)).thenAnswer(inv -> {
                held = newer;
                return List.of();
            });

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
            assertThat(held).isEqualTo(newer);
            assertThat(registeredOn).containsExactly(7L);
            assertThat(released).isEmpty();
        }

        @Test
        void shouldKeepANewerHookOfAProjectThatAStaleReconcileReleases() {
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            WebhookSet newer = held.withProjectHook(
                    Objects.requireNonNull(held.registration()),
                    new WebhookSet.Hook(UUID.randomUUID(), 7L, "77", "hash"));
            when(monitors.monitoredNativeIds(1L)).thenAnswer(inv -> {
                held = newer;
                return Set.of(8L);
            });

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.SUPERSEDED);
            assertThat(held).isEqualTo(newer);
            assertThat(released).isEmpty();
        }

        @Test
        void shouldKeepAGroupHookWhenNoProjectHookCanReplaceIt() {
            storeLostGroupHook();
            monitor(7L);
            refusing.add(7L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
        }

        @Test
        void shouldKeepAGroupHookWhenAProjectHookHasAnUnknownOutcome() {
            storeLostGroupHook();
            monitor(7L);
            failCreationOn(7L, answer(HttpStatus.BAD_GATEWAY));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.API_ERROR);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            assertThat(registrations).hasSize(1);
        }

        /** An example is an address that the GitLab instance does not allow as a webhook target. */
        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"BAD_REQUEST", "UNPROCESSABLE_CONTENT"})
        void shouldGoOnWithTheOtherProjectsWhenGitLabRejectsTheHookOfOne(HttpStatus refusal) {
            monitor(7L, 8L);
            failCreationOn(7L, answer(refusal));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_INCOMPLETE);
            assertThat(storedHooks()).containsOnlyKeys(8L);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();
        }

        @Test
        void shouldNotTakeARefusedTokenForARefusalOfTheProjects() {
            monitor(7L, 8L);
            failCreationOn(7L, answer(HttpStatus.UNAUTHORIZED));

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(problems).isEmpty();
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
        }

        /** GitLab also answers 404 for a webhook that it hides from the token, so the webhook can still exist. */
        @ParameterizedTest
        @EnumSource(
                value = HttpStatus.class,
                names = {"FORBIDDEN", "NOT_FOUND"})
        void shouldKeepAGroupHookThatGitLabHidesWhenNoProjectIsMonitored(HttpStatus refusal) {
            storeLostGroupHook();
            refuseGroupHooks(refusal);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.registered()).isFalse();
            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED);
            assertThat(result.httpStatus()).isEqualTo(refusal.value());
            assertThat(held).isEqualTo(groupHook(99L, "group-hash"));
            assertThat(released).isEmpty();
            assertThat(registrations).isEmpty();
            verify(operations, never()).releaseHooks(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
        }

        @Test
        void shouldLeaveProjectHooksToTheServerThatKnowsTheirNewerKey() {
            monitor(7L);
            service(credential(NEXT_KEY, KEY)).registerWebhook(workspace);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.ROUTING_KEY_UNKNOWN);
            assertThat(released).isEmpty();
            assertThat(registeredOn).containsExactly(7L);
        }

        @Test
        void shouldKeepAFailingProjectVisibleWhenAnotherProjectDelivers() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            when(webhookClient.latestDelivery(1L, HookParent.PROJECT, 7L, 100L))
                    .thenReturn(Delivery.HTTP_ERROR, Delivery.UNKNOWN, Delivery.SUCCESS);
            when(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 101L)).thenReturn(Delivery.SUCCESS);
            webhookService.checkWebhookHealth();
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_HTTP_ERROR);
            webhookService.checkWebhookHealth();
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_HTTP_ERROR);
            webhookService.checkWebhookHealth();
            assertThat(problems).isEmpty();
            assertThat(registeredOn).containsExactly(7L, 8L);
        }

        @Test
        void shouldReRegisterADeletedProjectHookOnTheHealthCheck() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            String url = registered.getFirst().url();
            projectHooks.remove(7L);

            webhookService.checkWebhookHealth();

            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
            assertThat(registeredOn).containsExactly(7L, 8L, 7L);
            assertThat(registered.getLast().url()).isNotEqualTo(url);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
        }

        @Test
        void shouldKeepReportingRefusedHooksOnTheNextReconcileWhenGitLabLostTheStoredOnes() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L);
            webhookService.registerWebhook(workspace);
            projectHooks.remove(7L);
            refusing.add(7L);
            webhookService.checkWebhookHealth();
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L));
            assertThat(released).isEmpty();

            GitLabWebhookRegistrationResult next = webhookService.registerWebhook(workspace);

            assertThat(next.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED);
        }

        @Test
        void shouldReplaceOnlyTheProjectHookThatGitLabDisabled() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            String url = registered.getFirst().url();
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(100L, url, "disabled"))));

            webhookService.checkWebhookHealth();

            assertThat(released).extracting(Resource::resourceId).containsExactly("100");
            assertThat(registeredOn).containsExactly(7L, 8L, 7L);
            assertThat(registered.getLast().url()).isNotEqualTo(url);
            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 102L, 8L, 101L));
        }

        /** One webhook on each of the projects 7 and 8 as an earlier version stored them: one URL, without an identity. */
        private String storeProjectHooksOfAnEarlierVersion() {
            String url = releaseCandidateUrl(KEY, ROUTE) + "?hephaestus_resource=" + UUID.randomUUID();
            String hash = ProviderResourceAdapter.fingerprint(url);
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(41L, url, "executable"))));
            projectHooks.put(8L, new ArrayList<>(List.of(new WebhookInfo(42L, url, "executable"))));
            held = WebhookSet.projects(
                    REGISTRATION,
                    List.of(
                            new WebhookSet.Hook(UUID.randomUUID(), 7L, "41", hash),
                            new WebhookSet.Hook(UUID.randomUUID(), 8L, "42", hash)));
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L, 8L);
            return hash;
        }

        @Test
        void shouldReplaceTheProjectHooksOfAnEarlierVersionOnTheHealthCheck() {
            String hash = storeProjectHooksOfAnEarlierVersion();

            webhookService.checkWebhookHealth();

            assertThat(storedHooks()).containsExactlyInAnyOrderEntriesOf(Map.of(7L, 100L, 8L, 101L));
            assertThat(registered)
                    .extracting(config -> proven(webhookSecretToken, config).projectId())
                    .containsExactly(7L, 8L);
            assertThat(released).extracting(Resource::resourceId).containsExactly("41", "42");
            assertThat(released).extracting(Resource::ownershipHash).containsOnly(hash);
        }

        @Test
        void shouldKeepAProjectHookOfAnEarlierVersionWhenGitLabDoesNotReplaceIt() {
            storeProjectHooksOfAnEarlierVersion();
            refusing.add(7L);
            failCreationOn(8L, answer(HttpStatus.BAD_GATEWAY));
            WebhookSet before = held;

            webhookService.checkWebhookHealth();

            assertThat(held).isEqualTo(before);
            assertThat(released).isEmpty();
            assertThat(registrations).as("the unknown outcome on project 8").hasSize(1);
        }

        /** Their stored fingerprints match what GitLab has, but the receiver refuses what they deliver. */
        @Test
        void shouldReportTheProblemWhenGitLabRefusesToReplaceTheHooksOfAnEarlierVersion() {
            storeProjectHooksOfAnEarlierVersion();
            refusing.addAll(List.of(7L, 8L));

            webhookService.checkWebhookHealth();

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(registered).isEmpty();
        }

        /** One webhook at another public address, on project 8 or 7, stops the whole set. */
        @ParameterizedTest
        @ValueSource(longs = {7, 8})
        void shouldLeaveEveryProjectHookWhileOnePostsToAnotherPublicAddress(long foreign) {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            var stored = new ArrayList<WebhookSet.Hook>();
            for (long project : List.of(7L, 8L)) {
                String url = (project == foreign ? "https://original.example.com" : API_ORIGIN) + "/webhooks/gitlab";
                projectHooks.put(project, new ArrayList<>(List.of(new WebhookInfo(project + 30, url, "executable"))));
                stored.add(new WebhookSet.Hook(
                        UUID.randomUUID(),
                        project,
                        Long.toString(project + 30),
                        ProviderResourceAdapter.fingerprint(url)));
            }
            held = WebhookSet.projects(REGISTRATION, stored);
            WebhookSet before = held;
            // Project 9 has no webhook yet, and one of the stored webhooks belongs to a project that is not monitored.
            monitor(7L, 9L);

            webhookService.checkWebhookHealth();
            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.OTHER_PUBLIC_ADDRESS);
            assertThat(held).isEqualTo(before);
            assertThat(registeredOn).isEmpty();
            assertThat(released).isEmpty();
            verify(operations, never()).beginRegistration(anyLong(), anyLong(), anyLong(), anyLong(), any(), any());
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            // The way out after a real move: an admin deletes the old webhook at GitLab.
            projectHooks.remove(foreign);
            webhookService.checkWebhookHealth();

            assertThat(registeredOn).containsExactly(7L, 9L);
            assertThat(storedHooks()).containsOnlyKeys(7L, 9L);
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldReadAndReplaceEveryProjectHookAfterTheConfirmedMove() {
            var stored = new ArrayList<WebhookSet.Hook>();
            for (long project : List.of(7L, 8L)) {
                String url = OLD_ORIGIN + "/webhooks/gitlab/connections/" + CONNECTION_ID + "/key/" + project;
                projectHooks.put(project, new ArrayList<>(List.of(new WebhookInfo(project + 30, url, "executable"))));
                stored.add(new WebhookSet.Hook(
                        UUID.randomUUID(),
                        project,
                        Long.toString(project + 30),
                        ProviderResourceAdapter.fingerprint(url)));
            }
            held = WebhookSet.projects(REGISTRATION, stored);
            monitor(7L, 8L);
            installation.confirmMove();

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.PROJECT_HOOKS_REGISTERED);
            assertThat(registeredOn).containsExactly(7L, 8L);
            assertThat(released).extracting(Resource::resourceId).containsExactly("37", "38");
        }

        /** The stored URL is this server's own, so only GitLab shows that somebody changed the webhook. */
        @Test
        void shouldReadTheProjectHooksOnEachReconcileWhileOnePostsToAnotherPublicAddress() {
            monitor(7L);
            webhookService.registerWebhook(workspace);
            projectHooks.put(
                    7L,
                    new ArrayList<>(List.of(new WebhookInfo(100L, "https://original.example.com/webhooks/gitlab"))));
            problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
            monitor(7L, 9L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.OTHER_PUBLIC_ADDRESS);
            assertThat(registeredOn).containsExactly(7L);
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        }

        @Test
        void shouldShowTheRefusalOrTheOtherAddressAndNeverTheOneThatEnded() {
            String foreign = "https://original.example.com/webhooks/gitlab";
            held = WebhookSet.projects(
                    REGISTRATION,
                    List.of(new WebhookSet.Hook(
                            UUID.randomUUID(), 7L, "37", ProviderResourceAdapter.fingerprint(foreign))));
            monitor(7L);
            refusing.add(7L);
            problems.add(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);

            assertThat(webhookService.registerWebhook(workspace).reason())
                    .isEqualTo(GitLabWebhookRegistrationResult.Reason.HOOKS_REFUSED);

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);

            refusing.clear();
            projectHooks.put(7L, new ArrayList<>(List.of(new WebhookInfo(37L, foreign))));

            assertThat(webhookService.registerWebhook(workspace).reason())
                    .isEqualTo(GitLabWebhookRegistrationResult.Reason.OTHER_PUBLIC_ADDRESS);

            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        }

        @Test
        void shouldMissTheHooksWhileTheyDifferFromTheMonitoredProjects() {
            monitor(7L);
            webhookService.registerWebhook(workspace);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();

            monitor(7L, 8L);
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
            webhookService.registerWebhook(workspace);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();

            monitor(8L);
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
            webhookService.registerWebhook(workspace);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();
        }

        @Test
        void shouldNotMissTheHookOfAProjectThatRefusedItUntilTheCredentialChanges() {
            monitor(7L, 8L);
            refusing.add(8L);
            webhookService.registerWebhook(workspace);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();

            // The refusal of one project does not hide another project without a webhook.
            monitor(7L, 8L, 9L);
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();

            monitor(7L, 8L);
            when(connection.getCredentialsGeneration()).thenReturn(CREDENTIALS_GENERATION + 1);
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
        }

        @Test
        void shouldMissTheHooksAfterANewTokenWhenGitLabRefusedAllOfThem() {
            monitor(7L);
            refusing.add(7L);
            webhookService.registerWebhook(workspace);
            assertThat(problems).containsExactly(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();

            when(connection.getCredentialsGeneration()).thenReturn(CREDENTIALS_GENERATION + 1);

            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
        }

        @Test
        void shouldMissTheHookOfANewProjectWhenGitLabRefusedAllEarlierOnes() {
            monitor(7L);
            refusing.add(7L);
            webhookService.registerWebhook(workspace);

            monitor(7L, 8L);
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
            webhookService.registerWebhook(workspace);

            assertThat(storedHooks()).containsOnlyKeys(8L);
            assertThat(withoutWebhook).containsExactly(7L);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();
        }

        @Test
        void shouldAskOnlyOnceForAGroupWithoutAMonitoredProject() {
            webhookService.registerWebhook(workspace);
            assertThat(webhookService.hasMissingHooks(1L)).isFalse();

            monitor(7L);
            assertThat(webhookService.hasMissingHooks(1L)).isTrue();
        }

        @Test
        void shouldHookARefusingProjectOnTheHealthCheckAfterItsAnswerChanged() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L, 8L);
            refusing.add(8L);
            webhookService.registerWebhook(workspace);
            refusing.clear();

            webhookService.checkWebhookHealth();

            assertThat(storedHooks()).containsOnlyKeys(7L, 8L);
        }

        @Test
        void shouldAskGitLabAgainOnTheHealthCheckAfterItRefusedEveryHook() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            problems.add(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
            monitor(7L);

            webhookService.checkWebhookHealth();

            assertThat(storedHooks()).containsOnlyKeys(7L);
            assertThat(problems).isEmpty();
        }

        @Test
        void shouldReportEachDeliveryProblemBesideAnotherProblem() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            problems.add(ConnectionProblemType.CREDENTIAL_EXPIRING);
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            when(webhookClient.latestDelivery(1L, HookParent.PROJECT, 7L, 100L)).thenReturn(Delivery.HTTP_ERROR);
            when(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 101L)).thenReturn(Delivery.CONNECTION_ERROR);

            webhookService.checkWebhookHealth();

            assertThat(problems)
                    .containsExactlyInAnyOrder(
                            ConnectionProblemType.CREDENTIAL_EXPIRING,
                            ConnectionProblemType.WEBHOOK_HTTP_ERROR,
                            ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
        }

        @Test
        void shouldKeepADeliveryProblemWhenItsHookDoesNotAnswerWhileAnotherFails() {
            when(accounts.activeSourceAccounts()).thenAnswer(inv -> List.of(workspace));
            monitor(7L, 8L);
            webhookService.registerWebhook(workspace);
            when(webhookClient.latestDelivery(1L, HookParent.PROJECT, 7L, 100L))
                    .thenReturn(Delivery.CONNECTION_ERROR, Delivery.UNKNOWN);
            when(webhookClient.latestDelivery(1L, HookParent.PROJECT, 8L, 101L))
                    .thenReturn(Delivery.SUCCESS, Delivery.HTTP_ERROR);

            webhookService.checkWebhookHealth();
            webhookService.checkWebhookHealth();

            assertThat(problems)
                    .containsExactlyInAnyOrder(
                            ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);
        }

        @Test
        void shouldLeaveTheHooksToTheReconcileThatHoldsTheConnection() {
            when(locks.lock(any())).thenReturn(Optional.empty());
            monitor(7L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.reason()).isEqualTo(GitLabWebhookRegistrationResult.Reason.IN_PROGRESS);
            verify(webhookClient, never()).listGroupWebhooks(anyLong(), anyLong());
            verify(webhookClient, never()).registerProjectWebhook(anyLong(), anyLong(), any());
        }

        @Test
        void shouldKeepAStoredGroupHookThatStillExistsWhenTheListingIsRefused() {
            refuseGroupHooks(HttpStatus.FORBIDDEN);
            String url = connectionUrl(webhookSecretToken);
            lenient()
                    .when(webhookClient.getGroupWebhook(1L, 42L, 99L))
                    .thenReturn(Optional.of(new WebhookInfo(99L, url)));
            held = groupHook(99L, ProviderResourceAdapter.fingerprint(url));
            monitor(7L);

            GitLabWebhookRegistrationResult result = webhookService.registerWebhook(workspace);

            assertThat(result.webhookId()).isEqualTo(99L);
            assertThat(groupHookId()).isEqualTo(99L);
            assertThat(released).isEmpty();
            verify(webhookClient, never()).registerProjectWebhook(anyLong(), anyLong(), any());
        }
    }
}
