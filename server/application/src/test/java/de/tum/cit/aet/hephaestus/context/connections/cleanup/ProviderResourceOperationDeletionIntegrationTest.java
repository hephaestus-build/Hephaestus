package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceCleanupList;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceCleanupServices;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReleaseProviderResourceCleanupRequestDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SecurityRetentionDeletionProof;
import de.tum.cit.aet.hephaestus.testconfig.WithMockUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.io.Serial;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@SecurityRetentionDeletionProof(
        table = "provider_resource_operation",
        resolution = "resolutionDeletesTheRetainedIdentity",
        adminRelease = "adminReleaseDeletesAnOrphanAndRecordsItsConfirmation")
class ProviderResourceOperationDeletionIntegrationTest extends AbstractWorkspaceIntegrationTest {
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
    private PlatformTransactionManager manager;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ProviderResourceCleanupAdminService admin;

    @Autowired
    private ProviderResourceCleanupList cleanups;

    @Autowired
    private ApplicationContext beans;

    @PersistenceContext
    private @Nullable EntityManager entities;

    private final TestClock clock = new TestClock();
    private final FakeProvider provider = new FakeProvider();
    private final List<UUID> created = new ArrayList<>();
    private ProviderResourceCleanupServices services;
    private ProviderResourceCleanupDispatcher dispatcher;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(manager);
        services = new ProviderResourceCleanupServices(
                beans,
                Objects.requireNonNull(entities),
                new PublicApiUrls(AuthPropertiesFixture.defaults()),
                ignored -> provider,
                changesWhen(() -> true),
                clock);
        dispatcher = services.dispatcher(changesWhen(() -> true), new SimpleMeterRegistry());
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
    void resolutionDeletesTheRetainedIdentity() {
        UUID id = pending();
        provider.upstream.clear();
        dispatcher.dispatch(id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_resource_operation WHERE id = ?", Long.class, id))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation_owner WHERE operation_id = ?",
                        Long.class,
                        id))
                .isZero();
    }

    @Test
    void adminReleaseDeletesAnOrphanAndRecordsItsConfirmation() {
        var actor = persistAccount("operation admin " + UUID.randomUUID());
        UUID id = pending();
        String identity = rows.findById(id).orElseThrow().getIdentityHash();
        transactions.executeWithoutResult(status -> references.deleteAll(references.findByOperation_Id(id)));
        http.post()
                .uri("/admin/provider-resource-cleanup/" + id + "/release")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + actor.getId()))
                .bodyValue(new ReleaseProviderResourceCleanupRequestDTO(true, identity))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_resource_operation WHERE id = ?", Long.class, id))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT actor_account_id FROM config_audit_event WHERE entity_type = 'PROVIDER_RESOURCE_RELEASE' AND entity_id = ?",
                        Long.class,
                        id.toString()))
                .isEqualTo(actor.getId());
    }

    @Test
    @WithMockUser(authorities = "workspace_admin")
    void aWorkspaceOnlyAdministratorCannotReleaseTheIdentity() {
        UUID id = pending();
        var row = rows.findById(id).orElseThrow();
        assertThatThrownBy(() -> admin.releaseOrphan(id, true, row.getIdentityHash()))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(rows.existsById(id)).isTrue();
    }

    @Test
    @WithMockUser(authorities = "app_admin")
    void substitutedWorkspaceAndConnectionIdsReleaseNothing() {
        var actor = persistAccount("mismatch admin " + UUID.randomUUID());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(actor.getId()).toString(), new String[] {"app_admin"}, "operation-admin"));
        UUID id = pending();
        var reference = references.findByOperation_Id(id).getFirst();
        var row = rows.findById(id).orElseThrow();
        String identity = row.getIdentityHash();
        assertThatThrownBy(() ->
                        admin.release(reference.getWorkspaceId() + 1, reference.getConnectionId(), id, true, identity))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() ->
                        admin.release(reference.getWorkspaceId(), reference.getConnectionId() + 1, id, true, identity))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(rows.existsById(id)).isTrue();
    }

    @Test
    void absenceAfterAnUncertainDeleteCannotAdmitAReusedIdentity() {
        UUID id = pending();
        ProviderResource target = rows.findById(id).orElseThrow().resource();
        dispatcher.dispatch(id);
        assertThat(rows.findById(id).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);
        assertThat(provider.removals).containsExactly(target.resourceId());
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> services.adoption.requireAdoptableHooks(List.of(target))))
                .isInstanceOf(ResponseStatusException.class);
        provider.upstream.clear();
        clock.now = clock.now.plusSeconds(61);
        dispatcher.dispatch(id);
        assertThat(rows.findById(id).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.CONFIRMATION_REQUIRED);
        provider.upstream.put(target.resourceId(), "replacement with reused ID");
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> services.adoption.requireAdoptableHooks(List.of(target))))
                .isInstanceOf(ResponseStatusException.class);
        String freshId = target.resourceId() + "-fresh";
        transactions.executeWithoutResult(
                status -> services.adoption.requireAdoptableHooks(List.of(subscription(freshId))));
        provider.upstream.put(freshId, "fresh adopted subscription");
        provider.completeAcceptedRemovals();
        clock.now = clock.now.plusSeconds(600);
        dispatcher.dispatch(id);
        assertThat(provider.upstream).containsOnlyKeys(freshId);
        assertThat(provider.removals).containsExactly(target.resourceId());
        assertThat(rows.existsById(id)).isTrue();
    }

    /** The removal at the provider ends between the read of the owners and the first use of the operation. */
    @Test
    void shouldReadTheProgressOfARemovalThatEndsAtTheSameMoment() {
        UUID id = pending();
        var owner = references.findByOperation_Id(id).getFirst();
        long workspaceId = owner.getWorkspaceId();
        long connectionId = owner.getConnectionId();
        var ends = new TransactionTemplate(manager);
        ends.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var endingReferences = mock(ProviderResourceOperationOwnerRepository.class);
        when(endingReferences.findByWorkspaceIdAndConnectionId(workspaceId, connectionId))
                .thenAnswer(call -> {
                    var read = references.findByWorkspaceIdAndConnectionId(workspaceId, connectionId);
                    ends.executeWithoutResult(status -> {
                        jdbc.update("DELETE FROM provider_resource_operation_owner WHERE operation_id = ?", id);
                        jdbc.update("DELETE FROM provider_resource_operation WHERE id = ?", id);
                    });
                    return read;
                });
        var operations = new ProviderResourceOperations(
                rows, endingReferences, beans.getBeanProvider(ProviderResourceAdapter.class), beans, clock);

        var progress = transactions.execute(status -> operations.progressOf(workspaceId, connectionId));

        assertThat(progress).singleElement().satisfies(removal -> {
            assertThat(removal.id()).isEqualTo(id);
            assertThat(removal.state()).isEqualTo(ProviderResourceOperationState.PENDING);
        });
        assertThat(rows.existsById(id)).isFalse();
        assertThat(services.operations.progressOf(workspaceId, connectionId)).isEmpty();
    }

    @Test
    void shouldEndWithoutAnAdminWhenTheProviderLimitsTheFirstRemovalAndConfirmsTheSecond() {
        UUID id = pending();
        provider.answers.addAll(
                List.of(ProviderResourceAdapter.Removal.LIMITED, ProviderResourceAdapter.Removal.TERMINAL_SUCCESS));

        dispatcher.dispatch(id);
        assertThat(rows.findById(id).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);
        clock.now = clock.now.plusSeconds(61);
        dispatcher.dispatch(id);

        assertThat(provider.removals).hasSize(2);
        assertThat(rows.existsById(id)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = CrashPoint.class,
            names = {"BEFORE_DISPATCH", "AFTER_DISPATCH"})
    void aCrashCannotTurnAPossibleDispatchIntoProofOfAbsence(CrashPoint point) {
        UUID id = pending();
        provider.crash = point;
        assertThatThrownBy(() -> dispatcher.dispatch(id)).isInstanceOf(SimulatedCrash.class);
        assertThat(rows.findById(id).orElseThrow().getRemovalAttempts())
                .isEqualTo(point == CrashPoint.BEFORE_DISPATCH ? 0 : 1);
        provider.upstream.clear();
        clock.now = clock.now.plusSeconds(601);
        dispatcher.dispatch(id);
        assertThat(rows.existsById(id)).isEqualTo(point == CrashPoint.AFTER_DISPATCH);
        if (point == CrashPoint.AFTER_DISPATCH) {
            assertThat(rows.findById(id).orElseThrow().getState())
                    .isEqualTo(ProviderResourceOperationState.CONFIRMATION_REQUIRED);
        }
    }

    @Test
    void shouldAllowOnlyAnInstanceAdminToReleaseThroughTheOwningConnectionEndpoint() {
        UUID id = pending();
        var ref = references.findByOperation_Id(id).getFirst();
        Workspace owner = workspaces.findById(ref.getWorkspaceId()).orElseThrow();
        long member = Objects.requireNonNull(ensureAdminMembership(owner).getAccountId());
        String path = "/workspaces/" + owner.getWorkspaceSlug() + "/connections/" + ref.getConnectionId()
                + "/provider-resource-cleanup/" + id + "/release";
        var body = new ReleaseProviderResourceCleanupRequestDTO(
                true, rows.findById(id).orElseThrow().getIdentityHash());
        http.post()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(rows.existsById(id)).isTrue();
        http.post()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + member))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(rows.existsById(id)).isFalse();
        assertThat(references.findByWorkspaceIdAndConnectionId(owner.getId(), ref.getConnectionId()))
                .isEmpty();

        assertThat(jdbc.queryForObject(
                        "SELECT actor_account_id FROM config_audit_event WHERE entity_type = 'PROVIDER_RESOURCE_RELEASE' AND entity_id = ?",
                        Long.class,
                        id.toString()))
                .isEqualTo(member);
    }

    @Test
    void shouldLeaveTheRemovalOfAnotherOrganizationToItAndTakeOnlyAnOrphan(@Autowired JwtDecoder decoder) {
        var actor = persistInstanceAdmin("instance admin " + UUID.randomUUID());
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(
                        decoder.decode("mock-jwt-verified-admin-" + actor.getId()),
                        List.of(
                                new SimpleGrantedAuthority("app_admin"),
                                FactorGrantedAuthority.withAuthority(FactorGrantedAuthority.WEBAUTHN_AUTHORITY)
                                        .issuedAt(Instant.now())
                                        .build())));
        UUID id = pending();
        var before = rows.findById(id).orElseThrow();
        var another = new OrganizationContext(Long.MAX_VALUE, "another.example.test", false);

        another.fromFirstHost().run(() -> {
            ScheduledLocks.free(jdbc, ProviderResourceCleanupDispatcher.class, "reconcile");
            dispatcher.reconcile();
            assertThat(rows.findById(id).orElseThrow().getAttemptEpoch())
                    .as("the pass of another organization cannot authorize the removal, so it takes no attempt")
                    .isEqualTo(before.getAttemptEpoch());
            assertThat(admin.ofInstance(0, 100).getContent())
                    .extracting(shown -> shown.removal().id())
                    .doesNotContain(id);
            assertThatThrownBy(() -> admin.releaseOrphan(id, true, before.getIdentityHash()))
                    .isInstanceOf(ResponseStatusException.class);
        });
        assertThat(rows.existsById(id)).isTrue();

        transactions.executeWithoutResult(status -> references.deleteAll(references.findByOperation_Id(id)));
        another.fromFirstHost()
                .run(() -> assertThat(admin.ofInstance(0, 100).getContent())
                        .extracting(shown -> shown.removal().id())
                        .contains(id));
    }

    @Test
    void shouldRejectAnOrphanReleaseForAFenceWithASurvivingConnection() {
        UUID id = pending();
        var actor = persistAccount("release actor " + UUID.randomUUID());
        var body = new ReleaseProviderResourceCleanupRequestDTO(
                true, rows.findById(id).orElseThrow().getIdentityHash());
        http.post()
                .uri("/admin/provider-resource-cleanup/" + id + "/release")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + actor.getId()))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(rows.existsById(id)).isTrue();
    }

    @Test
    void shouldReadOperationsOnlyThroughTheirScopedOwnerAndExposeOwnersToInstanceAdmins() {
        UUID mine = pending();
        UUID other = pending();
        var ref = references.findByOperation_Id(mine).getFirst();
        String slug = workspaces.findById(ref.getWorkspaceId()).orElseThrow().getWorkspaceSlug();
        // An instance admin reads a workspace only as its member.
        var actor =
                ensureAdminMembership(workspaces.findById(ref.getWorkspaceId()).orElseThrow());
        String token = "mock-jwt-admin-" + Objects.requireNonNull(actor.getAccountId());
        http.get()
                .uri("/workspaces/" + slug + "/connections/" + ref.getConnectionId() + "/provider-resource-cleanup")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(mine.toString())
                .jsonPath("$.content[0].owners.length()")
                .isEqualTo(0)
                .jsonPath("$.content[0].release")
                .isEqualTo("AVAILABLE");
        http.get()
                .uri("/admin/provider-resource-cleanup?size=100")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id == '" + mine + "')].owners[0].workspaceSlug")
                .isEqualTo(List.of(slug))
                .jsonPath("$.content[?(@.id == '" + mine + "')].release")
                .isEqualTo(List.of("AT_CONNECTION"));
        assertThat(rows.existsById(other)).isTrue();
    }

    @Test
    void shouldSayWhyAWorkspaceAdminCannotReleaseARemoval() {
        UUID id = pending();
        var ref = references.findByOperation_Id(id).getFirst();
        Workspace owner = workspaces.findById(ref.getWorkspaceId()).orElseThrow();
        String token = "mock-jwt-member-"
                + Objects.requireNonNull(ensureAdminMembership(owner).getAccountId());

        assertThat(releaseShownTo(token, owner, ref.getConnectionId())).isEqualTo("INSTANCE_ADMIN_ONLY");

        jdbc.update("UPDATE provider_resource_operation SET state = 'REGISTERING' WHERE id = ?", id);
        assertThat(releaseShownTo(token, owner, ref.getConnectionId())).isEqualTo("REGISTERING");
    }

    private @Nullable String releaseShownTo(String token, Workspace owner, long connectionId) {
        var shown = new AtomicReference<String>();
        http.get()
                .uri("/workspaces/" + owner.getWorkspaceSlug() + "/connections/" + connectionId
                        + "/provider-resource-cleanup")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].release")
                .value(String.class, shown::set);
        return shown.get();
    }

    @Test
    void shouldShowAFreshConnectionUsingADifferentResourceInTheOwningWorkspace() {
        UUID id = pending();
        var reference = references.findByOperation_Id(id).getFirst();
        transactions.executeWithoutResult(status -> {
            var workspace = workspaces.findById(reference.getWorkspaceId()).orElseThrow();
            var former = connections.findById(reference.getConnectionId()).orElseThrow();
            ConnectionFixtures.reachState(former, ConnectionState.DISCONNECTED);
            connections.saveAndFlush(former);
            var replacement = new Connection(
                    workspace.getId(),
                    IntegrationKind.OUTLINE,
                    new OutlineConfig("https://outline.example.test", "replacement"));
            ConnectionFixtures.reachState(replacement, ConnectionState.ACTIVE);
            webhooks.replace(
                    connections.saveAndFlush(replacement),
                    WebhookSet.NONE,
                    ConnectionWebhookFixtures.subscription("fresh-" + id, "key/fresh-route"));
        });
        var projected = cleanups.ofConnection(reference.getWorkspaceId(), reference.getConnectionId(), 0, 25);
        assertThat(projected.content())
                .singleElement()
                .satisfies(row -> assertThat(row.replacementInUse()).isTrue());
    }

    @Test
    void shouldStartNoRemovalWhileAMigrationRunsAndLetAStartedOneHandOver() throws Exception {
        UUID waiting = pending();
        var before = rows.findById(waiting).orElseThrow();
        UUID started = pending();
        jdbc.update("UPDATE provider_resource_operation SET state = 'CHECKING' WHERE id = ?", started);

        try (var _ = RunningMigration.start(dataSource)) {
            dispatcher.dispatch(waiting);
            var unchanged = rows.findById(waiting).orElseThrow();
            assertThat(unchanged.getState()).isEqualTo(before.getState());
            assertThat(unchanged.getAttemptEpoch()).isEqualTo(before.getAttemptEpoch());
            assertThat(provider.removals).as("no removal reaches the provider").isEmpty();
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
    }

    @Test
    void shouldRetainAnUntrackedRemovalEvenAfterVerifiedAbsence() {
        UUID id = pending(true);
        ProviderResource target = rows.findById(id).orElseThrow().resource();
        assertThat(rows.findById(id).orElseThrow().getRemovalAttempts()).isEqualTo(1);
        provider.upstream.clear();
        dispatcher.dispatch(id);
        assertThat(rows.findById(id).orElseThrow().getState())
                .isEqualTo(ProviderResourceOperationState.CONFIRMATION_REQUIRED);
        assertThat(provider.removals).isEmpty();
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> services.adoption.requireAdoptableHooks(List.of(target))))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldCaptureTheHookOfAnEarlierDisconnectBeforeCredentialCompletionReplacesItsConfig() {
        UUID seed = pending();
        var reference = references.findByOperation_Id(seed).getFirst();
        long connectionId = reference.getConnectionId();
        String resourceId = rows.findById(seed).orElseThrow().resource().resourceId();
        transactions.executeWithoutResult(status -> {
            references.deleteAll(references.findByOperation_Id(seed));
            rows.deleteById(seed);
        });
        jdbc.update(
                "UPDATE connection SET provider_resource_cleanup_recorded_for_generation = NULL,"
                        + " provider_resource_cleanup_requested_at = now() WHERE id = ?",
                connectionId);
        UUID captured = transactions.execute(status -> {
            Connection owner = connections.findById(connectionId).orElseThrow();
            var fresh = new OutlineConfig("https://outline.example.test", owner.getProviderAccountId());
            Connection locked = services.registrations.prepareCredentialCompletion(owner, fresh, null);
            locked.setConfig(fresh);
            ReflectionTestUtils.setField(locked, "providerResourceCleanupRequestedAt", null);
            return references
                    .findByWorkspaceIdAndConnectionId(owner.getWorkspaceId(), connectionId)
                    .getFirst()
                    .getOperation()
                    .getId();
        });
        created.add(Objects.requireNonNull(captured));
        var target = rows.findById(captured).orElseThrow();
        assertThat(target.resource().resourceId()).isEqualTo(resourceId);
        assertThat(target.getRemovalAttempts()).isEqualTo(1);
    }

    @Test
    @WithMockUser(authorities = "app_admin")
    void shouldAuditEveryReferencingWorkspaceWhenAnInstanceAdminReleasesASharedFence() {
        var actor = persistAccount("shared operation admin " + UUID.randomUUID());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(actor.getId()).toString(), new String[] {"app_admin"}, "shared-admin"));
        UUID id = pending();
        var first = references.findByOperation_Id(id).getFirst();
        long otherWorkspace = Objects.requireNonNull(transactions.execute(status -> {
            Workspace other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("shared-" + UUID.randomUUID()));
            var target = rows.findById(id).orElseThrow().resource();
            var owner = new Connection(
                    other.getId(), IntegrationKind.OUTLINE, new OutlineConfig(target.origin(), "shared"));
            ConnectionFixtures.reachState(owner, ConnectionState.DISCONNECTED);
            owner = connections.saveAndFlush(owner);
            references.save(new ProviderResourceOperationOwner(
                    ProviderResourceCleanupServices.requesting(owner),
                    rows.findById(id).orElseThrow()));
            return other.getId();
        }));
        admin.release(
                first.getWorkspaceId(),
                first.getConnectionId(),
                id,
                true,
                rows.findById(id).orElseThrow().getIdentityHash());
        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM config_audit_event WHERE entity_type = 'PROVIDER_RESOURCE_RELEASE' AND entity_id = ?",
                        Long.class,
                        id.toString()))
                .containsExactlyInAnyOrder(first.getWorkspaceId(), otherWorkspace);
        assertThat(rows.existsById(id)).isFalse();
    }

    @Test
    @WithMockUser(authorities = "app_admin")
    void shouldRefuseAReleaseWhileTheExternalRegistrationIsStillInProgress() {
        var actor = persistAccount("registration admin " + UUID.randomUUID());
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(actor.getId()).toString(), new String[] {"app_admin"}, "registration-admin"));
        UUID seed = pending();
        var owner = references.findByOperation_Id(seed).getFirst();
        UUID registration = Objects.requireNonNull(transactions.execute(status -> {
            var record = rows.save(new ProviderResourceOperation(
                    new ProviderResource(
                            IntegrationKind.OUTLINE,
                            "https://outline.example.test",
                            ProviderResource.ResourceType.REGISTRATION,
                            "",
                            UUID.randomUUID().toString(),
                            null),
                    clock.instant()));
            references.save(new ProviderResourceOperationOwner(owner.requestedBy(), record));
            return record.getId();
        }));
        created.add(registration);
        assertThatThrownBy(() -> admin.release(
                        owner.getWorkspaceId(),
                        owner.getConnectionId(),
                        registration,
                        true,
                        rows.findById(registration).orElseThrow().getIdentityHash()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(rows.existsById(registration)).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE entity_type = 'PROVIDER_RESOURCE_RELEASE' AND entity_id = ?",
                        Long.class,
                        registration.toString()))
                .isZero();
    }

    @Test
    void shouldOmitTheTokenFingerprintFromAWorkspaceAdministratorsOperationResponse() {
        UUID seed = pending();
        var source = references.findByOperation_Id(seed).getFirst();
        Workspace workspace = workspaces.findById(source.getWorkspaceId()).orElseThrow();
        String fingerprint = SlackHeldResources.tokenFingerprint("test-token-" + seed);
        long connectionId = Objects.requireNonNull(transactions.execute(status -> {
            String team = "T-" + seed;
            var owner = ConnectionFixtures.slack(
                    workspace.getId(), new SlackConfig(team, "U-BOT", fingerprint, "Team", null));
            ConnectionFixtures.reachState(owner, ConnectionState.DISCONNECTED);
            owner = connections.saveAndFlush(owner);
            var record = rows.save(new ProviderResourceOperation(
                    new ProviderResource(
                            IntegrationKind.SLACK,
                            "https://slack.com",
                            ProviderResource.ResourceType.BOT_TOKEN,
                            team + "/U-BOT",
                            fingerprint,
                            null),
                    clock.instant()));
            created.add(record.getId());
            references.save(
                    new ProviderResourceOperationOwner(ProviderResourceCleanupServices.requesting(owner), record));
            return owner.getId();
        }));
        long member = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        String response = Objects.requireNonNull(http.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/connections/" + connectionId
                        + "/provider-resource-cleanup")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
        assertThat(response).isNotNull().doesNotContain(fingerprint).contains("BOT_TOKEN");
    }

    private UUID pending() {
        return pending(false);
    }

    private UUID pending(boolean earlierCallUntracked) {
        UUID id = transactions.execute(status -> {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("operation-" + suffix));
            Connection owner = new Connection(
                    workspace.getId(),
                    IntegrationKind.OUTLINE,
                    new OutlineConfig("https://outline.example.test", "removal"));
            provider.upstream.put(suffix, "owned old subscription");
            ConnectionFixtures.reachState(
                    owner, earlierCallUntracked ? ConnectionState.DISCONNECTED : ConnectionState.ACTIVE);
            if (earlierCallUntracked)
                ReflectionTestUtils.setField(owner, "providerResourceCleanupRequestedAt", clock.instant());
            owner = connections.saveAndFlush(owner);
            webhooks.replace(owner, WebhookSet.NONE, ConnectionWebhookFixtures.subscription(suffix, "key/route"));
            services.registrations.requestRemoval(owner);
            ConnectionFixtures.reachState(owner, ConnectionState.DISCONNECTED);
            ReflectionTestUtils.setField(owner, "providerResourceCleanupRequestedAt", null);

            return references
                    .findByWorkspaceIdAndConnectionId(workspace.getId(), owner.getId())
                    .getFirst()
                    .getOperation()
                    .getId();
        });
        created.add(Objects.requireNonNull(id));
        return id;
    }

    private static ProviderResource subscription(String nativeId) {
        return new ProviderResource(
                IntegrationKind.OUTLINE,
                "https://outline.example.test",
                ProviderResource.ResourceType.SUBSCRIPTION,
                "",
                nativeId,
                "ownership");
    }

    private static final class FakeProvider implements ProviderResourceAdapter {
        CrashPoint crash = CrashPoint.NONE;
        final Map<String, String> upstream = new ConcurrentHashMap<>();
        final List<String> removals = new ArrayList<>();
        final Queue<Removal> answers = new ArrayDeque<>();

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.OUTLINE;
        }

        @Override
        public Removal remove(
                ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            if (crash == CrashPoint.BEFORE_DISPATCH) {
                crash = CrashPoint.NONE;
                throw new SimulatedCrash();
            }
            if (!upstream.containsKey(resource.resourceId())) return Removal.VERIFIED_ABSENT;
            if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
            removals.add(resource.resourceId());
            if (crash == CrashPoint.AFTER_DISPATCH) {
                crash = CrashPoint.NONE;
                throw new SimulatedCrash();
            }
            return Objects.requireNonNullElse(answers.poll(), Removal.AWAITING_CONFIRMATION);
        }

        void completeAcceptedRemovals() {
            removals.forEach(upstream::remove);
        }
    }

    enum CrashPoint {
        NONE,
        BEFORE_DISPATCH,
        AFTER_DISPATCH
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
