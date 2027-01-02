package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures.groupHook;
import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceCleanupServices;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookSetupFixture;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The project webhooks of a GitLab connection on a tier without group webhooks, through the real adapter and PostgreSQL
 * coordination, with GitLab's project webhook API faked in memory.
 */
class GitLabProjectHookRemovalIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final PublicApiUrls RECEIVER =
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test")));

    @Autowired
    private ProviderResourceOperationRepository rows;

    @Autowired
    private ProviderResourceOperationOwnerRepository references;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionWebhooks webhooks;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private ActiveGitLabStops stops;

    @Autowired
    private ApplicationContext beans;

    @PersistenceContext
    private @Nullable EntityManager entities;

    /** GitLab's webhooks by project, each a map from webhook id to url. */
    private final Map<Long, Map<Long, String>> gitlab = new ConcurrentHashMap<>();

    private final List<UUID> created = new ArrayList<>();
    /** The webhooks post to the address of the organization. */
    private String url;

    private String hash;
    private String nextUrl;
    private String nextHash;
    private GitLabWebhookClient client;
    private ProviderResourceRegistrations registrations;
    private ProviderResourceCleanups cleanups;
    private WebhookRegistrar registrar;
    private ProviderResourceCleanupDispatcher dispatcher;
    private long groupId;

    @BeforeEach
    void setUp() {
        url = RECEIVER.originUri("/webhooks/gitlab/connections/1/key/route").toString();
        hash = ProviderResource.fingerprint(url);
        nextUrl = RECEIVER.originUri("/webhooks/gitlab/connections/1/key/next").toString();
        nextHash = ProviderResource.fingerprint(nextUrl);
        groupId = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
        client = mock(GitLabWebhookClient.class);
        when(client.listProjectWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(2), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(client.deregisterProjectWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> {
                    call.getArgument(4, ProviderWriteGuard.class).requireAllowed("gitlab.webhook.delete");
                    Map<Long, String> listed = gitlab.get((long) call.getArgument(2));
                    return listed != null && listed.remove((long) call.getArgument(3)) != null;
                });
        var clients = new StaticListableBeanFactory();
        clients.addBean("client", client);
        var services = new ProviderResourceCleanupServices(
                beans,
                Objects.requireNonNull(entities),
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                resources -> new GitLabResourceAdapter(
                        clients.getBeanProvider(GitLabWebhookClient.class),
                        clients.getBeanProvider(GitLabTokenRotationClient.class),
                        resources,
                        new InstanceWebhooksFixture(RECEIVER)),
                changesWhen(() -> true),
                Clock.systemUTC());
        cleanups = services.cleanups;
        registrar = services.registrar();
        dispatcher = services.dispatcher(changesWhen(() -> true), new SimpleMeterRegistry());
        registrations = fixtureSql.asWorkspaceCaller(services.registrations);
        connections = fixtureSql.asWorkspaceCaller(connections);
        webhooks = fixtureSql.asWorkspaceCaller(webhooks);
    }

    @AfterEach
    void removeOwnFences() {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            for (UUID id : created) {
                rows.deleteById(id);
            }
        });
    }

    private Connection owner(Map<Long, Long> projectHooks) {
        Connection owner = connect("project-hooks-");
        UUID registration = UUID.randomUUID();
        var stored = new ArrayList<Hook>();
        for (var hook : projectHooks.entrySet()) {
            stored.add(hook(hook.getKey(), hook.getValue(), hash));
            gitlab.computeIfAbsent(hook.getKey(), ignored -> new ConcurrentHashMap<>())
                    .put(hook.getValue(), url);
        }
        store(owner, ConnectionWebhookFixtures.projects(registration, stored));
        return reload(owner);
    }

    private Connection connect(String slug) {
        return connect(slug, ORIGIN);
    }

    private Connection connect(String slug, String origin) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                slug + UUID.randomUUID().toString().substring(0, 8)));
        return Objects.requireNonNull(fixtureSql
                .transactionsOf(workspace.getId())
                .execute(status -> {
                    Connection connection = new Connection(
                            workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(origin, groupId, null));

                    connection.setCredentials(
                            new BearerToken("project-hook-token-" + workspace.getId(), null), converter);
                    ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
                    return connections.saveAndFlush(connection);
                }));
    }

    private TransactionTemplate in(Connection owner) {
        return fixtureSql.transactionsOf(owner.getWorkspaceId());
    }

    private Connection reload(Connection owner) {
        return connections
                .findByIdAndWorkspaceId(owner.getId(), owner.toRef().workspaceId())
                .orElseThrow();
    }

    private static Hook hook(long projectId, long hookId, String ownershipHash) {
        return new Hook(UUID.randomUUID(), projectId, Long.toString(hookId), ownershipHash);
    }

    private void store(Connection owner, WebhookSet next) {
        ConnectionWebhookFixtures.store(
                in(owner), connections, webhooks, owner.toRef().workspaceId(), owner.getId(), next);
    }

    private WebhookSet hooksOf(Connection owner) {
        return webhooks.find(owner.toRef().workspaceId(), owner.getId());
    }

    /** The stored project webhooks, each as {@code projectId:hookId}. */
    private List<String> projectHooksOf(Connection owner) {
        return hooksOf(owner).projectHooks().stream()
                .map(hook -> hook.projectId() + ":" + hook.nativeId())
                .toList();
    }

    /** A captured removal, read inside its transaction: the removal behind a reference is a lazy proxy. */
    private record Captured(UUID id, ProviderResource resource) {}

    private List<Captured> operationsOf(Connection owner) {
        var found = Objects.requireNonNull(in(owner)
                .execute(status ->
                        references.findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), owner.getId()).stream()
                                .map(ProviderResourceOperationOwner::getOperation)
                                .map(operation -> new Captured(operation.getId(), operation.resource()))
                                .toList()));
        found.forEach(operation -> created.add(operation.id()));
        return found;
    }

    /** A group webhook of a 1.0 release candidate, which stored no ownership. */
    private Connection releaseCandidateGroupHook() {
        Connection owner = connect("group-hook-");
        store(owner, groupHook(77L, null));
        return reload(owner);
    }

    private Hook groupHookOf(Connection owner) {
        return hooksOf(owner).single().orElseThrow();
    }

    private ProviderResource projectHook(long projectId, long hookId) {
        return projectHook(projectId, hookId, hash);
    }

    private ProviderResource projectHook(long projectId, long hookId, String ownershipHash) {
        return new ProviderResource(
                IntegrationKind.GITLAB,
                ORIGIN,
                ResourceType.PROJECT_HOOK,
                groupId + "/" + projectId,
                Long.toString(hookId),
                ownershipHash);
    }

    private ProviderResource registration(long projectId, String ownershipHash) {
        return new ProviderResource(
                IntegrationKind.GITLAB,
                ORIGIN,
                ResourceType.REGISTRATION,
                groupId + "/" + projectId,
                UUID.randomUUID().toString(),
                ownershipHash);
    }

    private UUID begin(Connection owner, ProviderResource registration) {
        return begin(owner, hooksOf(owner), registration);
    }

    private UUID begin(Connection owner, WebhookSet read, ProviderResource registration) {
        UUID intent = registrations.beginRegistration(
                owner.toRef().workspaceId(),
                owner.getId(),
                owner.getLifecycleGeneration(),
                owner.getCredentialsGeneration(),
                read,
                registration);
        created.add(intent);
        return intent;
    }

    /** Creates the webhook of a replacement set at GitLab and records its registration. */
    private UUID createNext(Connection owner, long projectId, long hookId) {
        UUID intent = begin(owner, registration(projectId, nextHash));
        gitlab.computeIfAbsent(projectId, ignored -> new ConcurrentHashMap<>()).put(hookId, nextUrl);
        return intent;
    }

    /** Completes the replacement set of projects 7 and 8 with the webhooks 50 and 51. */
    private boolean adoptNext(Connection owner, List<UUID> intents) {
        return registrations.completeRegistrations(
                owner.getWorkspaceId(),
                owner.getId(),
                Map.of(
                        intents.get(0), projectHook(7L, 50L, nextHash),
                        intents.get(1), projectHook(8L, 51L, nextHash)),
                ignored -> ConnectionWebhookFixtures.projects(
                        UUID.randomUUID(), List.of(hook(7L, 50L, nextHash), hook(8L, 51L, nextHash))));
    }

    /** A concurrent change to the connection, which supersedes its open registrations. */
    private void change(Connection owner) {
        configure(
                owner,
                config -> config.withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null)));
    }

    /** Another writer's change to the stored settings, without a new lifecycle or credential generation. */
    private void configure(Connection owner, UnaryOperator<GitLabConfig> update) {
        in(owner).executeWithoutResult(status -> {
            Connection current = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                    .orElseThrow();
            current.setConfig(update.apply((GitLabConfig) current.getConfig()));
            connections.saveAndFlush(current);
        });
    }

    /** Releases the webhooks of {@code projects} for the connection as {@code owner} and {@code read} were read. */
    private void release(Connection owner, WebhookSet read, Set<Long> projects) {
        registrations.releaseHooks(
                owner.toRef().workspaceId(),
                owner.getId(),
                owner.getLifecycleGeneration(),
                owner.getCredentialsGeneration(),
                read,
                hook -> projects.contains(Objects.requireNonNull(hook.projectId())));
    }

    @Test
    void shouldRemoveTheHookOfEveryProjectOnDisconnect() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));

        in(owner)
                .executeWithoutResult(status -> registrations.requestRemoval(connections
                        .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                        .orElseThrow()));
        List<Captured> pending = operationsOf(owner);
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(pending)
                .extracting(operation -> operation.resource().parentId())
                .containsExactlyInAnyOrder(groupId + "/7", groupId + "/8");
        assertThat(gitlab.get(7L)).isEmpty();
        assertThat(gitlab.get(8L)).isEmpty();
        assertThat(pending)
                .allSatisfy(
                        operation -> assertThat(rows.existsById(operation.id())).isFalse());
    }

    /** A copy of the database at its own address holds the webhooks of the installation that it was copied from. */
    @Test
    void shouldLeaveTheHooksAtAnotherPublicAddressOnDisconnect() {
        String live = "https://original.example.test/webhooks/gitlab/connections/1/key/route";
        String hash = ProviderResource.fingerprint(live);
        Connection owner = connect("project-hooks-");
        List<Hook> stored = List.of(hook(7L, 40L, hash), hook(8L, 41L, hash));
        store(owner, ConnectionWebhookFixtures.projects(UUID.randomUUID(), stored));
        gitlab.put(7L, new ConcurrentHashMap<>(Map.of(40L, live)));
        gitlab.put(8L, new ConcurrentHashMap<>(Map.of(41L, live)));

        in(owner).executeWithoutResult(status -> registrations.requestRemoval(reload(owner)));
        List<Captured> pending = operationsOf(owner);
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(gitlab.get(8L)).containsOnlyKeys(41L);
        assertThat(hooksOf(owner).hooks()).containsExactlyInAnyOrderElementsOf(stored);
        assertThat(pending)
                .hasSize(2)
                .allSatisfy(operation -> assertThat(
                                rows.findById(operation.id()).orElseThrow().getState())
                        .isEqualTo(ProviderResourceOperationState.CONFIRMATION_REQUIRED));
    }

    @Test
    void shouldReleaseOnlyTheHookOfAProjectThatIsNoLongerMonitored() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));

        release(owner, hooksOf(owner), Set.of(7L));
        List<Captured> pending = operationsOf(owner);
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(pending)
                .singleElement()
                .satisfies(operation ->
                        assertThat(operation.resource().resourceId()).isEqualTo("40"));
        assertThat(gitlab.get(7L)).isEmpty();
        assertThat(gitlab.get(8L)).containsOnlyKeys(41L);
        assertThat(projectHooksOf(owner)).containsExactly("8:41");
    }

    /** GitLab numbers the webhooks of each instance, so two workspaces on two instances can hold the same number. */
    @Test
    void shouldRemoveOnlyTheHookOnItsOwnOriginAndProjectWhenOthersHaveTheSameNativeId() {
        String elsewhere = "https://other-gitlab.example.test";
        Connection owner = owner(Map.of(7L, 40L, 8L, 40L));
        Connection neighbour = connect("project-hooks-", elsewhere);
        store(neighbour, ConnectionWebhookFixtures.projects(UUID.randomUUID(), List.of(hook(7L, 40L, hash))));
        in(owner).executeWithoutResult(status -> {
            Connection stored = reload(owner);
            registrations.requestRemoval(stored);
            registrations.forgetHooks(stored);
            ConnectionFixtures.reachState(stored, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(stored);
        });
        List<Captured> pending = operationsOf(owner);
        assertThat(pending)
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 40L), projectHook(8L, 40L));

        // The neighbour can store the same number while the removal waits, because it names another webhook.
        ProviderResource theirs = onOrigin(elsewhere, projectHook(8L, 40L));
        UUID intent = begin(neighbour, onOrigin(elsewhere, registration(8L, hash)));
        assertThat(registrations.completeRegistration(
                        neighbour.toRef().workspaceId(),
                        neighbour.getId(),
                        intent,
                        theirs,
                        held -> held.withProjectHook(Objects.requireNonNull(held.registration()), hook(8L, 40L, hash))))
                .isTrue();
        pending.stream()
                .filter(operation -> operation.resource().equals(projectHook(7L, 40L)))
                .forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(gitlab.get(7L)).doesNotContainKey(40L);
        assertThat(gitlab.get(8L)).as("the other project of the same group").containsKey(40L);
        assertThat(operationsOf(owner)).extracting(Captured::resource).containsExactly(projectHook(8L, 40L));
        assertThat(projectHooksOf(owner)).isEmpty();
        assertThat(projectHooksOf(neighbour)).as("the other instance").containsExactly("7:40", "8:40");

        // The neighbour's own disconnect captures its webhooks, not those of the first instance.
        in(neighbour).executeWithoutResult(status -> registrations.requestRemoval(reload(neighbour)));
        assertThat(operationsOf(neighbour))
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(onOrigin(elsewhere, projectHook(7L, 40L)), theirs);
    }

    private static ProviderResource onOrigin(String origin, ProviderResource resource) {
        return new ProviderResource(
                resource.kind(),
                origin,
                resource.type(),
                resource.parentId(),
                resource.resourceId(),
                resource.ownershipHash());
    }

    @Test
    void shouldKeepANewerHookOfTheSameProjectWhenAStaleReconcileReleasesTheOldOne() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        WebhookSet read = hooksOf(owner);
        store(owner, read.withProjectHook(Objects.requireNonNull(read.registration()), hook(7L, 60L, hash)));

        assertThatThrownBy(() -> release(owner, read, Set.of(7L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(projectHooksOf(owner)).containsExactly("7:60", "8:41");
        assertThat(operationsOf(owner)).isEmpty();
    }

    @Test
    void shouldKeepTheHooksOfAReconnectedConnectionWhenAStaleReconcileReleasesThem() {
        Connection owner = owner(Map.of(7L, 40L));
        WebhookSet read = hooksOf(owner);
        // The webhooks are the ones that the reconcile read, so only the generations tell the connections apart.
        in(owner).executeWithoutResult(status -> {
            Connection current = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.getWorkspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
            ConnectionFixtures.reachState(current, ConnectionState.ACTIVE);
            connections.saveAndFlush(current);
        });

        assertThatThrownBy(() -> release(owner, read, Set.of(7L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(projectHooksOf(owner)).containsExactly("7:40");
        assertThat(operationsOf(owner)).isEmpty();
    }

    @Test
    void shouldBeginNoRegistrationWhenAnotherReconcileChangedTheSet() {
        Connection owner = owner(Map.of(7L, 40L));
        WebhookSet read = hooksOf(owner);
        store(owner, read.withProjectHook(Objects.requireNonNull(read.registration()), hook(8L, 41L, hash)));
        Connection sameHookInANewRegistration = owner(Map.of(9L, 42L));
        WebhookSet readFirst = hooksOf(sameHookInANewRegistration);
        store(
                sameHookInANewRegistration,
                ConnectionWebhookFixtures.projects(UUID.randomUUID(), List.of(hook(9L, 42L, hash))));

        assertThatThrownBy(() -> begin(owner, read, registration(10L, hash)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> begin(sameHookInANewRegistration, readFirst, registration(10L, hash)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(operationsOf(owner)).isEmpty();
        assertThat(operationsOf(sameHookInANewRegistration)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotAdoptASetWhenDiscoveryAlreadyReadOneOfItsRegistrations(boolean removed) {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        List<UUID> intents = List.of(createNext(owner, 7L, 50L), createNext(owner, 8L, 51L));
        cleanups.recordDiscovered(intents.getFirst(), List.of(projectHook(7L, 50L, nextHash)));
        if (removed) {
            operationsOf(owner).stream()
                    .filter(operation -> operation.resource().type() == ResourceType.PROJECT_HOOK)
                    .forEach(operation -> dispatcher.dispatch(operation.id()));
            assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        }

        assertThat(adoptNext(owner, intents)).isFalse();

        assertThat(projectHooksOf(owner)).containsExactly("7:40", "8:41");
        List<Captured> pending = operationsOf(owner);
        assertThat(pending)
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 50L, nextHash), projectHook(8L, 51L, nextHash));
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));
        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(gitlab.get(8L)).containsOnlyKeys(41L);
    }

    @Test
    void shouldNotAdoptASetWhenOneOfItsRegistrationsDisappeared() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        List<UUID> intents = List.of(createNext(owner, 7L, 50L), createNext(owner, 8L, 51L));
        registrations.cancelRegistration(owner.getWorkspaceId(), owner.getId(), intents.getLast());

        assertThat(adoptNext(owner, intents)).isFalse();

        assertThat(projectHooksOf(owner)).containsExactly("7:40", "8:41");
        assertThat(operationsOf(owner))
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 50L, nextHash), projectHook(8L, 51L, nextHash));
    }

    @Test
    void shouldCaptureALateHookUnderTheGroupThatRequestedIt() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);
        ProviderResource late = projectHook(7L, 50L, nextHash);
        // Another group now; a removal under it would look for the webhook in the wrong place.
        configure(owner, config -> new GitLabConfig(ORIGIN, groupId + 1, null));

        assertThat(registrations.completeRegistration(
                        owner.getWorkspaceId(),
                        owner.getId(),
                        intent,
                        late,
                        ignored -> ConnectionWebhookFixtures.projects(
                                UUID.randomUUID(), List.of(hook(7L, 50L, nextHash)))))
                .isFalse();

        assertThat(operationsOf(owner)).extracting(Captured::resource).containsExactly(late);
    }

    @Test
    void shouldKeepTheRegistrationWhenItsResultNamesAnotherParent() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);

        assertThatThrownBy(() -> registrations.discardRegistration(
                        owner.getWorkspaceId(), owner.getId(), intent, projectHook(8L, 50L, nextHash)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(operationsOf(owner)).extracting(Captured::id).containsExactly(intent);
    }

    @Test
    void shouldKeepALateHookForAnInstanceAdminWhenItsConnectionWasErased() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);
        ProviderResource late = projectHook(7L, 50L, nextHash);
        in(owner)
                .executeWithoutResult(status -> Objects.requireNonNull(entities)
                        .createNativeQuery("DELETE FROM connection WHERE id = :id AND workspace_id = :workspaceId")
                        .setParameter("id", owner.getId())
                        .setParameter("workspaceId", owner.getWorkspaceId())
                        .executeUpdate());

        assertThat(registrations.completeRegistration(
                        owner.getWorkspaceId(), owner.getId(), intent, late, held -> held))
                .isFalse();

        assertThat(rows.existsById(intent)).isFalse();
        assertThat(rows.findByIdentityHash(late.identity())).hasValueSatisfying(operation -> {
            created.add(operation.getId());
            assertThat(operation.resource()).isEqualTo(late);
        });
    }

    /** The Stop does not change the connection, so the registration that GitLab answers after it still completes. */
    @Test
    void shouldReleaseTheHookOfAProjectThatWasStoppedWhileGitLabRegisteredIt() {
        Connection owner = connect("project-hooks-");
        ConnectionFixtures.confirmRoot(owner, new Connection.Root(groupId, AccountType.ORG, "group", null));
        connections.saveAndFlush(owner);
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, ORIGIN)
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, ORIGIN));
        }
        var workspace = workspaces.findById(owner.getWorkspaceId()).orElseThrow();
        long workspaceId = workspace.getId();
        long source = WorkspaceTestFixtures.sourceId(workspaceId);
        fixtureSql
                .asWorkspaceCaller(connected)
                .saveAllAndFlush(List.of(
                        ConnectedProjectFixtures.connected(workspaceId, source, "group/kept", 7L),
                        ConnectedProjectFixtures.connected(workspaceId, source, "group/stopped", 8L)));
        when(client.listGroupWebhooks(anyLong(), anyLong(), anyLong()))
                .thenThrow(WebClientResponseException.create(
                        404, "Not Found", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        when(client.listProjectWebhooks(anyLong(), anyLong(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(2), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(client.registerProjectWebhook(anyLong(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> {
                    long project = call.getArgument(2);
                    WebhookConfig hook = call.getArgument(3);
                    if (project == 8L)
                        monitorService.removeRepositoryFromMonitor(
                                workspace.getWorkspaceSlug(), owner.getId(), "group/stopped");
                    gitlab.computeIfAbsent(project, ignored -> new ConcurrentHashMap<>())
                            .put(project + 33, hook.url());
                    return new WebhookInfo(project + 33, hook.url());
                });
        assertThat(check(workspace.getId())).isEqualTo(WebhookRegistrar.Outcome.COMPLETE);

        assertThat(OrganizationJobs.workspace(owner.getWorkspaceId())
                        .call(() -> stops.find(owner.getWorkspaceId()))
                        .orElseThrow()
                        .excludes(8L))
                .as("the Stop committed")
                .isTrue();
        assertThat(projectHooksOf(owner)).containsExactly("7:40", "8:41");

        assertThat(check(workspace.getId())).isEqualTo(WebhookRegistrar.Outcome.COMPLETE);
        operationsOf(owner).forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(projectHooksOf(owner)).containsExactly("7:40");
        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(gitlab.get(8L)).isEmpty();
    }

    private WebhookRegistrar.Outcome check(long workspaceId) {
        WebhookSetup setup = GitLabWebhookSetupFixture.setup(client, RECEIVER);
        return OrganizationJobs.workspace(workspaceId)
                .call(() -> registrar.check(workspaceId, setup, false, Duration.ZERO));
    }

    @Test
    void shouldRegisterNoHookWhileAMigrationRuns() throws Exception {
        Connection owner = owner(Map.of(7L, 40L));
        ProviderResource registration = registration(8L, hash);
        long operations = rows.count();

        try (var _ = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> begin(owner, registration)).isInstanceOf(MaintenanceInProgressException.class);
        }

        assertThat(rows.count()).as("no registration is recorded").isEqualTo(operations);
        assertThat(gitlab.get(8L)).as("no webhook reaches GitLab").isNullOrEmpty();
    }

    @Test
    void shouldKeepTheHooksAnActiveConnectionHoldsWhenARegistrationIsSuperseded() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = begin(owner, registration(8L, hash));
        gitlab.computeIfAbsent(8L, ignored -> new ConcurrentHashMap<>()).put(51L, url);
        change(owner);

        boolean adopted = registrations.completeRegistration(
                owner.getWorkspaceId(),
                owner.getId(),
                intent,
                projectHook(8L, 51L),
                held -> held.withProjectHook(Objects.requireNonNull(held.registration()), hook(8L, 51L, hash)));

        assertThat(adopted).isFalse();
        assertThat(operationsOf(owner))
                .singleElement()
                .satisfies(operation -> assertThat(operation.resource()).isEqualTo(projectHook(8L, 51L)));
        assertThat(projectHooksOf(owner)).containsExactly("7:40");
    }

    @Test
    void shouldReplaceASetOfHooksInOneStep() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        List<UUID> intents = List.of(createNext(owner, 7L, 50L), createNext(owner, 8L, 51L));
        assertThat(operationsOf(owner)).extracting(Captured::id).containsExactlyInAnyOrderElementsOf(intents);

        assertThat(adoptNext(owner, intents)).isTrue();

        assertThat(projectHooksOf(owner)).containsExactly("7:50", "8:51");
        List<Captured> pending = operationsOf(owner);
        assertThat(pending)
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 40L), projectHook(8L, 41L));
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));
        assertThat(gitlab.get(7L)).containsOnlyKeys(50L);
        assertThat(gitlab.get(8L)).containsOnlyKeys(51L);
    }

    @Test
    void shouldKeepTheOldSetAndRemoveOnlyTheNewHooksWhenItsReplacementIsSuperseded() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        List<UUID> intents = List.of(createNext(owner, 7L, 50L), createNext(owner, 8L, 51L));
        change(owner);

        assertThat(adoptNext(owner, intents)).isFalse();

        List<Captured> pending = operationsOf(owner);
        assertThat(pending)
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 50L, nextHash), projectHook(8L, 51L, nextHash));
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));
        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(gitlab.get(8L)).containsOnlyKeys(41L);
        assertThat(projectHooksOf(owner)).containsExactly("7:40", "8:41");
    }

    @Test
    void shouldRemoveOnlyTheDiscardedHookOfAFailedReplacement() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);

        // The second call finds the registration closed.
        for (int call = 0; call < 2; call++) {
            registrations.discardRegistration(
                    owner.getWorkspaceId(), owner.getId(), intent, projectHook(7L, 50L, nextHash));
        }

        List<Captured> pending = operationsOf(owner);
        assertThat(pending).extracting(Captured::resource).containsExactly(projectHook(7L, 50L, nextHash));
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));
        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(projectHooksOf(owner)).containsExactly("7:40");
    }

    @Test
    void shouldRemoveNoHookOfAnAdoptedSetWhenDiscoveryRecordsItAfterwards() {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        List<UUID> intents = List.of(createNext(owner, 7L, 50L), createNext(owner, 8L, 51L));
        assertThat(adoptNext(owner, intents)).isTrue();

        cleanups.recordDiscovered(intents.getFirst(), List.of(projectHook(7L, 50L, nextHash)));

        assertThat(projectHooksOf(owner)).containsExactly("7:50", "8:51");
        assertThat(operationsOf(owner))
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 40L), projectHook(8L, 41L));
    }

    @Test
    void shouldRecordTheOwnershipOfAReleaseCandidateGroupHookOnce() {
        Connection owner = releaseCandidateGroupHook();
        Hook hook = groupHookOf(owner);

        assertThat(recordOwnership(owner, hook.id(), hash)).isTrue();

        assertThat(groupHookOf(owner)).isEqualTo(new Hook(hook.id(), null, "77", hash));
        assertThat(operationsOf(owner)).isEmpty();
        // A reconcile that read the connection before the first one recorded it records nothing.
        assertThat(recordOwnership(owner, hook.id(), nextHash)).isFalse();
        assertThat(recordOwnership(reload(owner), hook.id(), nextHash)).isFalse();
        assertThat(groupHookOf(owner).ownershipHash()).isEqualTo(hash);
    }

    @Test
    void shouldNotRecordOwnershipForAConnectionThatIsNoLongerActive() {
        Connection owner = releaseCandidateGroupHook();
        in(owner).executeWithoutResult(status -> {
            Connection stored = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.toRef().workspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(stored, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(stored);
        });

        assertThat(recordOwnership(reload(owner), groupHookOf(owner).id(), hash))
                .isFalse();
        assertThat(groupHookOf(owner).ownershipHash()).isNull();
    }

    @Test
    void shouldRecordNoOwnershipForAHookThatTheConnectionDoesNotHold() {
        Connection owner = releaseCandidateGroupHook();

        assertThat(recordOwnership(owner, UUID.randomUUID(), hash)).isFalse();

        assertThat(groupHookOf(owner).ownershipHash()).isNull();
    }

    private boolean recordOwnership(Connection read, UUID hook, String ownershipHash) {
        return registrations.recordOwnership(
                read.toRef().workspaceId(), read.getId(), read.getVersion(), hook, ownershipHash);
    }
}
