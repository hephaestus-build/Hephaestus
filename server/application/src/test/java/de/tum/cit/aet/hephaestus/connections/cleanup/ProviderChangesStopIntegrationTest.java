package de.tum.cit.aet.hephaestus.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.StoredGauges;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.HeldResourcesFixture;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.operations.settings.PublicAddressAdminController.ConfirmPublicAddressRequestDTO;
import de.tum.cit.aet.hephaestus.operations.settings.PublicAddressAdminController.PublicAddressDTO;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * With silent mode off, a database of another public address starts no change at a provider and keeps what is due.
 * After an instance admin confirms the address, each change runs.
 */
class ProviderChangesStopIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String OUTLINE = "https://outline.example.test";

    @Autowired
    private WebTestClient http;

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
    private CredentialReader credentials;

    @Autowired
    private ProviderChangesQuery providerChanges;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final FakeProvider provider = new FakeProvider();
    private TransactionTemplate transactions;
    private ConnectionResources resources;
    private ProviderResourceOperations providerResourceOperations;
    private ProviderResourceRegistrations registrations;
    private String admin;

    @BeforeEach
    void theDatabaseOfAnotherServer() {
        transactions = new TransactionTemplate(manager);
        var beans = new StaticListableBeanFactory();
        beans.addBean("provider", provider);
        resources = new ConnectionResources(
                connections,
                webhooks,
                credentials,
                HeldResourcesFixture.ofEachKind(new PublicApiUrls(AuthPropertiesFixture.defaults())));
        var coordination = new ProviderResourceOperations(
                rows,
                references,
                connections,
                resources,
                beans.getBeanProvider(ProviderResourceAdapter.class),
                mock(WorkspaceSummaryQuery.class),
                clock);
        ReflectionTestUtils.setField(coordination, "entityManager", Objects.requireNonNull(entities));
        providerResourceOperations = transactional(coordination);
        var removals = new ProviderResourceCleanups(
                rows, references, connections, resources, providerResourceOperations, event -> {}, clock);
        var target = new ProviderResourceRegistrations(
                rows,
                references,
                connections,
                webhooks,
                resources,
                providerResourceOperations,
                removals,
                providerChanges,
                event -> {},
                clock);
        ReflectionTestUtils.setField(target, "entityManager", Objects.requireNonNull(entities));
        registrations = transactional(target);
        admin = "mock-jwt-admin-"
                + persistInstanceAdmin("Address admin " + UUID.randomUUID()).getId();
        // Silent mode is off, so nothing but the address stops these changes.
        jdbc.update("INSERT INTO instance_settings (id, silent_mode_engaged, version) VALUES (1, FALSE, 0)");
        PublicAddressRows.store(jdbc, "https://old.example.org");
    }

    @Test
    void shouldRegisterAWebhookOnlyAfterTheAddressIsConfirmed() {
        Connection owner = outline(WebhookSet.NONE);
        Resource registration = registration();

        assertThatThrownBy(() -> beginRegistration(owner, registration))
                .isInstanceOf(PublicAddressNotConfirmedException.class);
        assertThat(operationsOf(owner)).isEmpty();

        confirm();

        UUID attempt = beginRegistration(owner, registration);
        assertThat(operationsOf(owner)).containsExactly(attempt);
    }

    @Test
    void shouldKeepTheWebhookOfTheOldAddressUntilTheAddressIsConfirmed() {
        WebhookSet stored = ConnectionWebhookFixtures.subscription("old-subscription", "key/route");
        Connection owner = outline(stored);

        assertThatThrownBy(() -> releaseHooks(owner, stored)).isInstanceOf(PublicAddressNotConfirmedException.class);
        assertThat(operationsOf(owner)).isEmpty();
        assertThat(webhooks.find(owner.getWorkspaceId(), owner.getId())).isEqualTo(stored);

        confirm();

        releaseHooks(owner, stored);
        assertThat(operationsOf(owner)).hasSize(1);
        assertThat(webhooks.find(owner.getWorkspaceId(), owner.getId())).isEqualTo(WebhookSet.NONE);
    }

    /** The search for a registration without an answer only reads, so it does not wait for the confirmation. */
    @Test
    void shouldFindALateSubscriptionAndKeepItUntilTheAddressIsConfirmed() {
        Connection owner = outline(WebhookSet.NONE);
        confirm();
        UUID registration = beginRegistration(owner, registration());
        hold();
        jdbc.update("UPDATE provider_resource_operation SET next_attempt_at = created_at WHERE id = ?", registration);
        provider.found = List.of(subscription("late-subscription"));

        dispatcher(providerChanges).dispatch(registration);

        UUID removal = operationsOf(owner).stream()
                .filter(id -> !id.equals(registration))
                .findFirst()
                .orElseThrow();
        var before = row(removal);
        dispatcher(providerChanges).dispatch(removal);
        assertThat(provider.asked).isZero();
        assertThat(row(removal)).isEqualTo(before);

        confirm();
        dispatcher(providerChanges).dispatch(removal);

        assertThat(provider.removals).containsExactly("late-subscription");
    }

    @Test
    void shouldLeaveARequestedRemovalDueAndSendItAfterTheAddressIsConfirmed() {
        UUID id = requestedRemoval();
        var before = row(id);

        dispatcher(providerChanges).dispatch(id);

        assertThat(provider.removals).isEmpty();
        assertThat(row(id)).as("no attempt is spent and the row stays due").isEqualTo(before);

        confirm();
        dispatcher(providerChanges).dispatch(id);

        assertThat(provider.removals).containsExactly("old-subscription");
        assertThat(row(id).attempts()).isEqualTo(1);
    }

    @Test
    void shouldSendNothingWhenAnAdminHoldsChangesBetweenTheClaimAndTheRequest() {
        UUID id = requestedRemoval();
        confirm();
        provider.beforeRequest = this::hold;

        dispatcher(providerChanges).dispatch(id);

        assertThat(provider.asked).as("the row was claimed").isEqualTo(1);
        assertThat(provider.removals).isEmpty();
        assertThat(row(id).attempts()).isZero();
        assertThat(row(id).state()).isEqualTo("PENDING");
        assertThat(holdsTheOldAddress(id)).as("nothing was tried").isTrue();

        confirm();
        provider.beforeRequest = () -> assertThat(holdsTheOldAddress(id))
                .as("the first real attempt runs")
                .isTrue();
        // The row is due at once, so nothing moves its deadline here.
        dispatcher(providerChanges).dispatch(id);

        assertThat(provider.removals).containsExactly("old-subscription");
        assertThat(holdsTheOldAddress(id)).as("a real attempt ended").isFalse();
    }

    @Test
    void shouldSendNothingWhenTheAddressCannotBeRead() {
        UUID id = requestedRemoval();
        confirm();
        var before = row(id);
        ProviderChangesQuery unreadable = () -> {
            throw new IllegalStateException("the settings row cannot be read");
        };

        assertThatThrownBy(() -> dispatcher(unreadable).dispatch(id)).isInstanceOf(IllegalStateException.class);

        assertThat(provider.removals).isEmpty();
        assertThat(row(id)).isEqualTo(before);
    }

    private UUID beginRegistration(Connection owner, Resource registration) {
        return registrations.beginRegistration(
                owner.getWorkspaceId(),
                owner.getId(),
                owner.getLifecycleGeneration(),
                owner.getCredentialsGeneration(),
                WebhookSet.NONE,
                registration);
    }

    private void releaseHooks(Connection owner, WebhookSet read) {
        registrations.releaseHooks(
                owner.getWorkspaceId(),
                owner.getId(),
                owner.getLifecycleGeneration(),
                owner.getCredentialsGeneration(),
                read,
                hook -> true);
    }

    /** The test builds the services itself, so it also opens the transactions that their methods declare. */
    @SuppressWarnings("unchecked")
    private <T> T transactional(T target) {
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(manager);
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(advice);
        return (T) proxy.getProxy();
    }

    private ProviderResourceCleanupDispatcher dispatcher(ProviderChangesQuery query) {
        var dispatcher = new ProviderResourceCleanupDispatcher(
                rows,
                references,
                resources,
                providerResourceOperations,
                registrations,
                query,
                manager,
                clock,
                metrics(rows));
        ReflectionTestUtils.setField(dispatcher, "entityManager", Objects.requireNonNull(entities));
        return dispatcher;
    }

    private Connection outline(WebhookSet held) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("address-" + UUID.randomUUID()));
            var owner =
                    new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(OUTLINE, "address"));
            ConnectionFixtures.reachState(owner, ConnectionState.ACTIVE);
            owner = connections.saveAndFlush(owner);
            webhooks.replace(owner, WebhookSet.NONE, held);
            return owner;
        }));
    }

    /** A disconnect: it ends access here at once and leaves the removal at the provider due. */
    private UUID requestedRemoval() {
        Connection owner = outline(ConnectionWebhookFixtures.subscription("old-subscription", "key/route"));
        transactions.executeWithoutResult(status -> {
            Connection current = connections.findById(owner.getId()).orElseThrow();
            registrations.requestRemoval(current);
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
        });
        return operationsOf(owner).getFirst();
    }

    /** Whether the team that owns the removal must wait before it connects at another address. */
    private boolean holdsTheOldAddress(UUID id) {
        return Boolean.TRUE.equals(
                transactions.execute(status -> providerResourceOperations.firstAttemptPendingElsewhere(
                        references.findByOperation_Id(id).getFirst().getConnection(),
                        new OutlineConfig("https://moved.example.test", null))));
    }

    private List<UUID> operationsOf(Connection owner) {
        return jdbc
                .queryForList(
                        "SELECT operation_id FROM provider_resource_operation_owner WHERE connection_id = ?",
                        UUID.class,
                        owner.getId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private Row row(UUID id) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var operation = rows.findById(id).orElseThrow();
            return new Row(
                    operation.getState().name(),
                    operation.getAttemptEpoch(),
                    operation.getRemovalAttempts(),
                    operation.getNextAttemptAt().toString());
        }));
    }

    private void confirm() {
        PublicAddressDTO read = body(http.get()
                .uri("/admin/settings/public-address")
                .headers(headers -> headers.setBearerAuth(admin))
                .exchange());
        body(http.put()
                .uri("/admin/settings/public-address")
                .headers(headers -> {
                    headers.setBearerAuth(admin);
                    headers.set(HttpHeaders.IF_MATCH, read.etag());
                })
                .bodyValue(new ConfirmPublicAddressRequestDTO(read.configuredAddress()))
                .exchange());
    }

    private void hold() {
        body(http.post()
                .uri("/admin/settings/public-address/hold")
                .headers(headers -> headers.setBearerAuth(admin))
                .exchange());
    }

    private static PublicAddressDTO body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(PublicAddressDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private static Resource registration() {
        return new Resource(
                IntegrationKind.OUTLINE,
                OUTLINE,
                ResourceType.REGISTRATION,
                "",
                UUID.randomUUID().toString(),
                null);
    }

    private static Resource subscription(String id) {
        return new Resource(IntegrationKind.OUTLINE, OUTLINE, ResourceType.SUBSCRIPTION, "", id, "ownership");
    }

    private record Row(String state, long epoch, long attempts, String nextAttemptAt) {}

    private static final class FakeProvider implements ProviderResourceAdapter {
        final List<String> removals = new ArrayList<>();
        int asked;
        List<Resource> found = List.of();

        Runnable beforeRequest = () -> {};

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.OUTLINE;
        }

        @Override
        public Discovery discoverRegistration(Resource registration, @Nullable CredentialBundle credential) {
            return new Discovery.Found(found);
        }

        @Override
        public Removal remove(
                Resource resource, @Nullable CredentialBundle credential, BooleanSupplier beforeDispatch) {
            asked++;
            Runnable step = beforeRequest;
            beforeRequest = () -> {};
            step.run();
            if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
            removals.add(resource.resourceId());
            return Removal.AWAITING_CONFIRMATION;
        }
    }

    private static ProviderResourceCleanupMetrics metrics(ProviderResourceOperationRepository rows) {
        var meters = new SimpleMeterRegistry();
        return new ProviderResourceCleanupMetrics(rows, new StoredGauges(meters, Clock.systemUTC()), meters);
    }
}
