package de.tum.cit.aet.hephaestus.connections.cleanup;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures.groupHook;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.StoredGauges;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.HeldResourcesFixture;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookService;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookServiceFixture;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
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
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The project webhooks of a GitLab connection on a tier without group webhooks, through the real adapter and PostgreSQL
 * coordination, with GitLab's project webhook API faked in memory.
 */
class GitLabProjectHookRemovalIntegrationTest extends BaseIntegrationTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final String URL = "https://receiver.example.test/webhooks/gitlab/connections/1/key/route";
    private static final String HASH = ProviderResourceAdapter.fingerprint(URL);
    private static final String NEXT_URL = "https://receiver.example.test/webhooks/gitlab/connections/1/key/next";
    private static final String NEXT_HASH = ProviderResourceAdapter.fingerprint(NEXT_URL);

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
    private CredentialReader credentials;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private RepositoryMonitorSources monitors;

    @Autowired
    private RepositoryToMonitorRepository monitorRows;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private ActiveGitLabStops stops;

    @PersistenceContext
    private @Nullable EntityManager entities;

    /** GitLab's webhooks by project, each a map from webhook id to URL. */
    private final Map<Long, Map<Long, String>> gitlab = new ConcurrentHashMap<>();

    private final List<UUID> created = new ArrayList<>();
    private GitLabWebhookClient client;
    private ProviderResourceRegistrations registrations;
    private ProviderResourceCleanupDispatcher dispatcher;
    private TransactionTemplate transactions;
    private long groupId;

    @BeforeEach
    void setUp() {
        groupId = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
        client = mock(GitLabWebhookClient.class);
        when(client.listProjectWebhooksWithCredentials(anyString(), anyString(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(2), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(client.deregisterProjectWebhookWithCredentials(anyString(), anyString(), anyLong(), anyLong()))
                .thenAnswer(call -> {
                    Map<Long, String> listed = gitlab.get((long) call.getArgument(2));
                    return listed != null && listed.remove((long) call.getArgument(3)) != null;
                });
        var clients = new StaticListableBeanFactory();
        clients.addBean("client", client);
        var adapters = new StaticListableBeanFactory();
        adapters.addBean(
                "gitlab",
                new GitLabResourceAdapter(
                        clients.getBeanProvider(GitLabWebhookClient.class),
                        new InstanceWebhooksFixture(new PublicApiUrls(
                                AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test"))))));

        var resources = new ConnectionResources(
                connections,
                webhooks,
                credentials,
                HeldResourcesFixture.ofEachKind(new PublicApiUrls(AuthPropertiesFixture.defaults())));
        ProviderResourceOperations coordination = new ProviderResourceOperations(
                rows,
                references,
                connections,
                resources,
                adapters.getBeanProvider(ProviderResourceAdapter.class),
                mock(WorkspaceSummaryQuery.class),
                Clock.systemUTC());
        ReflectionTestUtils.setField(coordination, "entityManager", Objects.requireNonNull(entities));
        var transactionsAdvice = new TransactionInterceptor();
        transactionsAdvice.setTransactionManager(manager);
        transactionsAdvice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(coordination);
        proxy.addAdvice(transactionsAdvice);
        ProviderResourceOperations operations = (ProviderResourceOperations) proxy.getProxy();
        var removals = new ProviderResourceCleanups(
                rows, references, connections, resources, operations, event -> {}, Clock.systemUTC());
        ProviderResourceRegistrations target = new ProviderResourceRegistrations(
                rows,
                references,
                connections,
                webhooks,
                resources,
                operations,
                removals,
                () -> true,
                event -> {},
                Clock.systemUTC());
        ReflectionTestUtils.setField(target, "entityManager", Objects.requireNonNull(entities));
        var registrationProxy = new ProxyFactory(target);
        registrationProxy.addAdvice(transactionsAdvice);
        registrations = (ProviderResourceRegistrations) registrationProxy.getProxy();
        dispatcher = new ProviderResourceCleanupDispatcher(
                rows,
                references,
                resources,
                operations,
                registrations,
                () -> true,
                manager,
                Clock.systemUTC(),
                metrics(rows));
        ReflectionTestUtils.setField(dispatcher, "entityManager", Objects.requireNonNull(entities));
        transactions = new TransactionTemplate(manager);
    }

    @AfterEach
    void removeOwnFences() {
        transactions.executeWithoutResult(status -> {
            for (UUID id : created) {
                references.deleteAll(references.findByOperation_Id(id));
                rows.deleteById(id);
            }
        });
    }

    private Connection owner(Map<Long, Long> projectHooks) {
        Connection owner = connect("project-hooks-");
        UUID registration = UUID.randomUUID();
        var stored = new ArrayList<Hook>();
        for (var hook : projectHooks.entrySet()) {
            stored.add(hook(hook.getKey(), hook.getValue(), HASH));
            gitlab.computeIfAbsent(hook.getKey(), ignored -> new ConcurrentHashMap<>())
                    .put(hook.getValue(), URL);
        }
        store(owner, WebhookSet.projects(registration, stored));
        return reload(owner);
    }

    private Connection connect(String slug) {
        return connect(slug, ORIGIN);
    }

    private Connection connect(String slug, String origin) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                    slug + UUID.randomUUID().toString().substring(0, 8)));
            Connection connection =
                    new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(origin, groupId, null));

            connection.setCredentials(new BearerToken("project-hook-token-" + workspace.getId(), null), converter);
            ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
            return connections.saveAndFlush(connection);
        }));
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
                transactions, connections, webhooks, owner.toRef().workspaceId(), owner.getId(), next);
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
    private record Captured(UUID id, Resource resource) {}

    private List<Captured> operationsOf(Connection owner) {
        var found = Objects.requireNonNull(transactions.execute(
                status -> references.findByWorkspaceIdAndConnection_Id(owner.getWorkspaceId(), owner.getId()).stream()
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

    private Resource projectHook(long projectId, long hookId) {
        return projectHook(projectId, hookId, HASH);
    }

    private Resource projectHook(long projectId, long hookId, String ownershipHash) {
        return new Resource(
                IntegrationKind.GITLAB,
                ORIGIN,
                ResourceType.PROJECT_HOOK,
                groupId + "/" + projectId,
                Long.toString(hookId),
                ownershipHash);
    }

    private Resource registration(long projectId, String ownershipHash) {
        return new Resource(
                IntegrationKind.GITLAB,
                ORIGIN,
                ResourceType.REGISTRATION,
                groupId + "/" + projectId,
                UUID.randomUUID().toString(),
                ownershipHash);
    }

    private UUID begin(Connection owner, Resource registration) {
        return begin(owner, hooksOf(owner), registration);
    }

    private UUID begin(Connection owner, WebhookSet read, Resource registration) {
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
        UUID intent = begin(owner, registration(projectId, NEXT_HASH));
        gitlab.computeIfAbsent(projectId, ignored -> new ConcurrentHashMap<>()).put(hookId, NEXT_URL);
        return intent;
    }

    /** Completes the replacement set of projects 7 and 8 with the webhooks 50 and 51. */
    private boolean adoptNext(Connection owner, List<UUID> intents) {
        return registrations.completeRegistrations(
                owner.getWorkspaceId(),
                owner.getId(),
                Map.of(
                        intents.get(0), projectHook(7L, 50L, NEXT_HASH),
                        intents.get(1), projectHook(8L, 51L, NEXT_HASH)),
                ignored -> WebhookSet.projects(
                        UUID.randomUUID(), List.of(hook(7L, 50L, NEXT_HASH), hook(8L, 51L, NEXT_HASH))));
    }

    /** A concurrent change to the connection, which supersedes its open registrations. */
    private void change(Connection owner) {
        configure(owner, config -> config.withTokenMetadata(new ConnectionConfig.TokenMetadata(null, Instant.EPOCH)));
    }

    /** Another writer's change to the stored settings, without a new lifecycle or credential generation. */
    private void configure(Connection owner, UnaryOperator<GitLabConfig> update) {
        transactions.executeWithoutResult(status -> {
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

        transactions.executeWithoutResult(status -> registrations.requestRemoval(connections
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
        String hash = ProviderResourceAdapter.fingerprint(live);
        Connection owner = connect("project-hooks-");
        List<Hook> stored = List.of(hook(7L, 40L, hash), hook(8L, 41L, hash));
        store(owner, WebhookSet.projects(UUID.randomUUID(), stored));
        gitlab.put(7L, new ConcurrentHashMap<>(Map.of(40L, live)));
        gitlab.put(8L, new ConcurrentHashMap<>(Map.of(41L, live)));

        transactions.executeWithoutResult(status -> registrations.requestRemoval(reload(owner)));
        List<Captured> pending = operationsOf(owner);
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(gitlab.get(8L)).containsOnlyKeys(41L);
        assertThat(hooksOf(owner).hooks()).containsExactlyInAnyOrderElementsOf(stored);
        assertThat(pending)
                .hasSize(2)
                .allSatisfy(operation -> assertThat(
                                rows.findById(operation.id()).orElseThrow().getState())
                        .isEqualTo(ProviderResourceOperation.State.CONFIRMATION_REQUIRED));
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
        store(neighbour, WebhookSet.projects(UUID.randomUUID(), List.of(hook(7L, 40L, HASH))));
        transactions.executeWithoutResult(status -> {
            Connection stored = reload(owner);
            registrations.requestRemoval(stored);
            ConnectionFixtures.reachState(stored, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(stored);
        });
        List<Captured> pending = operationsOf(owner);
        assertThat(pending)
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(projectHook(7L, 40L), projectHook(8L, 40L));

        // The neighbour can store the same number while the removal waits, because it names another webhook.
        Resource theirs = onOrigin(elsewhere, projectHook(8L, 40L));
        UUID intent = begin(neighbour, onOrigin(elsewhere, registration(8L, HASH)));
        assertThat(registrations.completeRegistration(
                        neighbour.toRef().workspaceId(),
                        neighbour.getId(),
                        intent,
                        theirs,
                        held -> held.withProjectHook(Objects.requireNonNull(held.registration()), hook(8L, 40L, HASH))))
                .isTrue();
        pending.stream()
                .filter(operation -> operation.resource().equals(projectHook(7L, 40L)))
                .forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(projectHooksOf(owner))
                .as("the other project of the same group")
                .containsExactly("8:40");
        assertThat(projectHooksOf(neighbour)).as("the other instance").containsExactly("7:40", "8:40");

        // The neighbour's own disconnect captures its webhooks, not those of the first instance.
        transactions.executeWithoutResult(status -> registrations.requestRemoval(reload(neighbour)));
        assertThat(operationsOf(neighbour))
                .extracting(Captured::resource)
                .containsExactlyInAnyOrder(onOrigin(elsewhere, projectHook(7L, 40L)), theirs);
    }

    private static Resource onOrigin(String origin, Resource resource) {
        return new Resource(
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
        store(owner, read.withProjectHook(Objects.requireNonNull(read.registration()), hook(7L, 60L, HASH)));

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
        transactions.executeWithoutResult(status -> {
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
        store(owner, read.withProjectHook(Objects.requireNonNull(read.registration()), hook(8L, 41L, HASH)));
        Connection sameHookInANewRegistration = owner(Map.of(9L, 42L));
        WebhookSet readFirst = hooksOf(sameHookInANewRegistration);
        store(sameHookInANewRegistration, WebhookSet.projects(UUID.randomUUID(), List.of(hook(9L, 42L, HASH))));

        assertThatThrownBy(() -> begin(owner, read, registration(10L, HASH)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> begin(sameHookInANewRegistration, readFirst, registration(10L, HASH)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(operationsOf(owner)).isEmpty();
        assertThat(operationsOf(sameHookInANewRegistration)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotAdoptASetWhenDiscoveryAlreadyReadOneOfItsRegistrations(boolean removed) {
        Connection owner = owner(Map.of(7L, 40L, 8L, 41L));
        List<UUID> intents = List.of(createNext(owner, 7L, 50L), createNext(owner, 8L, 51L));
        registrations.recordDiscovered(intents.getFirst(), List.of(projectHook(7L, 50L, NEXT_HASH)));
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
                .containsExactlyInAnyOrder(projectHook(7L, 50L, NEXT_HASH), projectHook(8L, 51L, NEXT_HASH));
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
                .containsExactlyInAnyOrder(projectHook(7L, 50L, NEXT_HASH), projectHook(8L, 51L, NEXT_HASH));
    }

    @Test
    void shouldCaptureALateHookUnderTheGroupThatRequestedIt() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);
        Resource late = projectHook(7L, 50L, NEXT_HASH);
        // Another group now; a removal under it would look for the webhook in the wrong place.
        configure(owner, config -> new GitLabConfig(ORIGIN, groupId + 1, null));

        assertThat(registrations.completeRegistration(
                        owner.getWorkspaceId(),
                        owner.getId(),
                        intent,
                        late,
                        ignored -> WebhookSet.projects(UUID.randomUUID(), List.of(hook(7L, 50L, NEXT_HASH)))))
                .isFalse();

        assertThat(operationsOf(owner)).extracting(Captured::resource).containsExactly(late);
    }

    @Test
    void shouldKeepTheRegistrationWhenItsResultNamesAnotherParent() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);

        assertThatThrownBy(() -> registrations.discardRegistration(
                        owner.getWorkspaceId(), owner.getId(), intent, projectHook(8L, 50L, NEXT_HASH)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(operationsOf(owner)).extracting(Captured::id).containsExactly(intent);
    }

    @Test
    void shouldKeepALateHookForAnInstanceAdminWhenItsConnectionWasErased() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = createNext(owner, 7L, 50L);
        Resource late = projectHook(7L, 50L, NEXT_HASH);
        transactions.executeWithoutResult(status -> Objects.requireNonNull(entities)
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
        if (providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, ORIGIN)
                .isEmpty()) {
            providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, ORIGIN));
        }
        var workspace = workspaces.findById(owner.getWorkspaceId()).orElseThrow();
        monitorRows.saveAllAndFlush(List.of(
                WorkspaceTestFixtures.repositoryMonitor(workspace, "group/kept", 7L),
                WorkspaceTestFixtures.repositoryMonitor(workspace, "group/stopped", 8L)));
        when(client.listGroupWebhooks(anyLong(), anyLong()))
                .thenThrow(WebClientResponseException.create(
                        404, "Not Found", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        when(client.listProjectWebhooks(anyLong(), anyLong()))
                .thenAnswer(call -> gitlab.getOrDefault((long) call.getArgument(1), Map.of()).entrySet().stream()
                        .map(hook -> new WebhookInfo(hook.getKey(), hook.getValue()))
                        .toList());
        when(client.registerProjectWebhook(anyLong(), anyLong(), any())).thenAnswer(call -> {
            long project = call.getArgument(1);
            WebhookConfig hook = call.getArgument(2);
            if (project == 8L)
                monitorService.removeRepositoryFromMonitor(workspace.getWorkspaceSlug(), "group/stopped");
            gitlab.computeIfAbsent(project, ignored -> new ConcurrentHashMap<>())
                    .put(project + 33, hook.url());
            return new WebhookInfo(project + 33, hook.url());
        });
        GitLabWebhookService service = webhookService();

        assertThat(service.registerWebhook(SourceAccount.from(workspace)).registered())
                .isTrue();

        assertThat(stops.find(owner.getWorkspaceId()).orElseThrow().excludes(8L))
                .as("the Stop committed")
                .isTrue();
        assertThat(projectHooksOf(owner)).containsExactly("7:40", "8:41");

        assertThat(service.registerWebhook(SourceAccount.from(workspace)).registered())
                .isTrue();
        operationsOf(owner).forEach(operation -> dispatcher.dispatch(operation.id()));

        assertThat(projectHooksOf(owner)).containsExactly("7:40");
        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(gitlab.get(8L)).isEmpty();
    }

    private GitLabWebhookService webhookService() {
        return GitLabWebhookServiceFixture.service(
                client,
                new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test"))),
                connectionService,
                registrations,
                monitors);
    }

    @Test
    void shouldRegisterNoHookWhileAMigrationRuns() throws Exception {
        Connection owner = owner(Map.of(7L, 40L));
        Resource registration = registration(8L, HASH);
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
        UUID intent = begin(owner, registration(8L, HASH));
        gitlab.computeIfAbsent(8L, ignored -> new ConcurrentHashMap<>()).put(51L, URL);
        change(owner);

        boolean adopted = registrations.completeRegistration(
                owner.getWorkspaceId(),
                owner.getId(),
                intent,
                projectHook(8L, 51L),
                held -> held.withProjectHook(Objects.requireNonNull(held.registration()), hook(8L, 51L, HASH)));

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
                .containsExactlyInAnyOrder(projectHook(7L, 50L, NEXT_HASH), projectHook(8L, 51L, NEXT_HASH));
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
                    owner.getWorkspaceId(), owner.getId(), intent, projectHook(7L, 50L, NEXT_HASH));
        }

        List<Captured> pending = operationsOf(owner);
        assertThat(pending).extracting(Captured::resource).containsExactly(projectHook(7L, 50L, NEXT_HASH));
        pending.forEach(operation -> dispatcher.dispatch(operation.id()));
        assertThat(gitlab.get(7L)).containsOnlyKeys(40L);
        assertThat(projectHooksOf(owner)).containsExactly("7:40");
    }

    @Test
    void shouldNotRemoveAHookThatTheConnectionHoldsWhenDiscoveryFindsIt() {
        Connection owner = owner(Map.of(7L, 40L));
        UUID intent = begin(owner, registration(7L, HASH));

        registrations.recordDiscovered(intent, List.of(projectHook(7L, 40L), projectHook(7L, 52L)));

        assertThat(operationsOf(owner))
                .filteredOn(operation -> !operation.id().equals(intent))
                .extracting(Captured::resource)
                .containsExactly(projectHook(7L, 52L));
    }

    @Test
    void shouldRecordTheOwnershipOfAReleaseCandidateGroupHookOnce() {
        Connection owner = releaseCandidateGroupHook();
        Hook hook = groupHookOf(owner);

        assertThat(recordOwnership(owner, hook.id(), HASH)).isTrue();

        assertThat(groupHookOf(owner)).isEqualTo(new Hook(hook.id(), null, "77", HASH));
        assertThat(operationsOf(owner)).isEmpty();
        // A reconcile that read the connection before the first one recorded it records nothing.
        assertThat(recordOwnership(owner, hook.id(), NEXT_HASH)).isFalse();
        assertThat(recordOwnership(reload(owner), hook.id(), NEXT_HASH)).isFalse();
        assertThat(groupHookOf(owner).ownershipHash()).isEqualTo(HASH);
    }

    @Test
    void shouldNotRecordOwnershipForAConnectionThatIsNoLongerActive() {
        Connection owner = releaseCandidateGroupHook();
        transactions.executeWithoutResult(status -> {
            Connection stored = connections
                    .findByIdAndWorkspaceId(owner.getId(), owner.toRef().workspaceId())
                    .orElseThrow();
            ConnectionFixtures.reachState(stored, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(stored);
        });

        assertThat(recordOwnership(reload(owner), groupHookOf(owner).id(), HASH))
                .isFalse();
        assertThat(groupHookOf(owner).ownershipHash()).isNull();
    }

    @Test
    void shouldRecordNoOwnershipForAHookThatTheConnectionDoesNotHold() {
        Connection owner = releaseCandidateGroupHook();

        assertThat(recordOwnership(owner, UUID.randomUUID(), HASH)).isFalse();

        assertThat(groupHookOf(owner).ownershipHash()).isNull();
    }

    private boolean recordOwnership(Connection read, UUID hook, String ownershipHash) {
        return registrations.recordOwnership(
                read.toRef().workspaceId(), read.getId(), read.getVersion(), hook, ownershipHash);
    }

    private static ProviderResourceCleanupMetrics metrics(ProviderResourceOperationRepository rows) {
        var meters = new SimpleMeterRegistry();
        return new ProviderResourceCleanupMetrics(rows, new StoredGauges(meters, Clock.systemUTC()), meters);
    }
}
