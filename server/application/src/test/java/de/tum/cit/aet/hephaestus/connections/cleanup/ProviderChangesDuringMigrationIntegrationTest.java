package de.tum.cit.aet.hephaestus.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceCleanupServices;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** While a migration runs, Hephaestus registers no webhook at a provider and starts no removal there. */
@Isolated("a running migration stops the work of every workspace")
class ProviderChangesDuringMigrationIntegrationTest extends BaseIntegrationTest {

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
    private PlatformTransactionManager manager;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationContext beans;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final List<String> removals = new ArrayList<>();
    private final List<UUID> created = new ArrayList<>();
    private ProviderResourceCleanupServices services;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(manager);
        services = new ProviderResourceCleanupServices(
                beans,
                Objects.requireNonNull(entities),
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                ignored -> new UnconfirmedRemovals(removals),
                () -> true,
                Clock.systemUTC());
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

    @Test
    void shouldRegisterNoHookWhileAMigrationRuns() throws Exception {
        String origin = "https://" + Unique.name("gitlab") + ".example.test";
        long group = Unique.id();
        String hash = ProviderResource.fingerprint("https://receiver.example.test/webhooks/gitlab/key/route");
        Connection owner = connect(
                IntegrationKind.GITLAB,
                new GitLabConfig(origin, group, null),
                ConnectionWebhookFixtures.projects(
                        UUID.randomUUID(), List.of(new Hook(UUID.randomUUID(), 7L, "40", hash))));
        var registration = new ProviderResource(
                IntegrationKind.GITLAB,
                origin,
                ResourceType.REGISTRATION,
                group + "/8",
                UUID.randomUUID().toString(),
                hash);
        WebhookSet read = webhooks.find(owner.getWorkspaceId(), owner.getId());

        try (var _ = RunningMigration.start(dataSource)) {
            assertThatThrownBy(() -> services.registrations.beginRegistration(
                            owner.getWorkspaceId(),
                            owner.getId(),
                            owner.getLifecycleGeneration(),
                            owner.getCredentialsGeneration(),
                            read,
                            registration))
                    .isInstanceOf(MaintenanceInProgressException.class);
        }

        assertThat(rows.findByIdentityHash(registration.identity()))
                .as("no registration is recorded")
                .isEmpty();
        assertThat(references.findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), owner.getId()))
                .isEmpty();
    }

    @Test
    void shouldStartNoRemovalWhileAMigrationRunsAndLetAStartedOneHandOver() throws Exception {
        var dispatcher = services.dispatcher(() -> true, new SimpleMeterRegistry());
        UUID waiting = pending();
        var before = rows.findById(waiting).orElseThrow();
        UUID started = pending();
        jdbc.update("UPDATE provider_resource_operation SET state = 'CHECKING' WHERE id = ?", started);

        try (var _ = RunningMigration.start(dataSource)) {
            dispatcher.dispatch(waiting);
            var unchanged = rows.findById(waiting).orElseThrow();
            assertThat(unchanged.getState()).isEqualTo(before.getState());
            assertThat(unchanged.getAttemptEpoch()).isEqualTo(before.getAttemptEpoch());
            assertThat(removals).as("no removal reaches the provider").isEmpty();
            assertThatThrownBy(() -> jdbc.update(
                            "UPDATE provider_resource_operation SET state = 'CHECKING' WHERE id = ?", waiting))
                    .hasMessageContaining("takes no new lease");
            assertThatThrownBy(() -> jdbc.update(
                            "UPDATE provider_resource_operation SET state = 'DISPATCHING' WHERE id = ?", waiting))
                    .as("a dispatch without an admitted attempt")
                    .hasMessageContaining("takes no new lease");
            assertThatThrownBy(() -> jdbc.update(
                            "UPDATE provider_resource_operation SET state = 'REGISTERING' WHERE id = ?", waiting))
                    .as("a new registration")
                    .hasMessageContaining("takes no new lease");
            assertThat(jdbc.update(
                            "UPDATE provider_resource_operation SET state = 'DISPATCHING' WHERE id = ?", started))
                    .as("a removal that started before the migration hands over")
                    .isOne();
        }

        dispatcher.dispatch(waiting);
        assertThat(rows.findById(waiting).orElseThrow().getAttemptEpoch()).isGreaterThan(before.getAttemptEpoch());
        assertThat(removals).as("the removal runs after the migration").hasSize(1);
    }

    /** The removal that a disconnect leaves due, which only the test dispatches. */
    private UUID pending() {
        Connection owner = connect(
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://outline.example.test", "removal"),
                ConnectionWebhookFixtures.subscription(Unique.name("subscription"), "key/route"));
        UUID id = Objects.requireNonNull(transactions.execute(status -> {
            Connection current = connections.findById(owner.getId()).orElseThrow();
            services.registrations.requestRemoval(current);
            ConnectionFixtures.reachState(current, ConnectionState.DISCONNECTED);
            return references
                    .findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), owner.getId())
                    .getFirst()
                    .getOperation()
                    .getId();
        }));
        created.add(id);
        return id;
    }

    private Connection connect(IntegrationKind kind, ConnectionConfig config, WebhookSet held) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.slug("migration")));
            var owner = new Connection(workspace.getId(), kind, config);
            ConnectionFixtures.reachState(owner, ConnectionState.ACTIVE);
            owner = connections.saveAndFlush(owner);
            webhooks.replace(owner, WebhookSet.NONE, held);
            return owner;
        }));
    }

    /** Outline, which accepts each removal without a confirmation. */
    private record UnconfirmedRemovals(List<String> removals) implements ProviderResourceAdapter {
        @Override
        public IntegrationKind kind() {
            return IntegrationKind.OUTLINE;
        }

        @Override
        public Removal remove(
                ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
            if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
            removals.add(resource.resourceId());
            return Removal.AWAITING_CONFIRMATION;
        }
    }
}
