package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class SourceProviderNamespacesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ExportRunner exportRunner;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionSettings connectionSettings;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private Outline outlineSources;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private PersonDataService persons;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private Removals removals;

    @Autowired
    private SourceSuppressions sources;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    @SuppressWarnings("try")
    void shouldWaitForErasureBeforeRegisteringASourceAndReadCommittedControlsAfterTheWait() throws Exception {
        databaseTestUtils.cleanDatabase();
        String host = UUID.randomUUID() + ".example.test";
        var original = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, "https://" + host));
        String aliasUrl = "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/";
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("namespace-fence"));
        var source = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(aliasUrl, "bound")));

        var writerPid = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Connection> writer;
            try (var admission = copies.erase()) {
                writer = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                    writerPid.set(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT" + " pg_backend_pid()", Integer.class)));
                    return ConnectionFixtures.connect(connectionLifecycle, source);
                }));
                await().atMost(Duration.ofSeconds(10))
                        .until(() -> writerPid.get() != 0
                                && Boolean.TRUE.equals(jdbc.queryForObject(
                                        "SELECT EXISTS(SELECT 1 FROM"
                                                + " pg_stat_activity WHERE"
                                                + " pid=? AND"
                                                + " wait_event='advisory')",
                                        Boolean.class,
                                        writerPid.get())));
                assertThat(writer.isDone()).isFalse();
                jdbc.update(
                        "INSERT INTO"
                                + " identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                                + " VALUES (?,?,?,?,'ERASED')",
                        UUID.randomUUID(),
                        original.getId(),
                        "native-42",
                        "");
            }
            assertThat(writer.get(10, TimeUnit.SECONDS).getState()).isEqualTo(ConnectionState.ACTIVE);
        }
        long aliasId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, aliasUrl)
                .orElseThrow()
                .getId());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM identity_restriction WHERE provider_id=? AND"
                                + " provider_user_key='native-42' AND provider_team_id=''",
                        Long.class,
                        aliasId))
                .isEqualTo(1L);
        assertThat(removals.isRemoved(aliasId, "native-42", null)).isTrue();
    }

    /**
     * An erasure holds the copy fence while it waits for a person's key, and a GitLab member event holds that key while
     * it waits for the connection. An activation that locked the connection and then waited for the copy fence closed
     * that cycle.
     */
    @Test
    void shouldHoldNoConnectionRowWhileAnActivationWaitsForTheCopyFence() throws Exception {
        databaseTestUtils.cleanDatabase();
        String host = UUID.randomUUID() + ".example.test";
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("activation-fence"));
        var source = connections.saveAndFlush(new Connection(
                workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig("https://" + host, "outline-team")));
        long connectionId = Objects.requireNonNull(source.getId());
        assertNoConnectionRowWhileTheWriterWaits(connectionId, () -> activate(source));
        assertThat(connections.findById(connectionId).orElseThrow().getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    /** A config update that moves the connection to another spelling of its server registers that namespace. */
    @Test
    void shouldHoldNoConnectionRowWhileAServerMoveWaitsForTheCopyFence() throws Exception {
        databaseTestUtils.cleanDatabase();
        String host = UUID.randomUUID() + ".example.test";
        var source = activate(
                IntegrationKind.OUTLINE, new OutlineConfig("HTTPS://" + host.toUpperCase(Locale.ROOT), "outline-team"));
        long workspaceId = source.getWorkspaceId();

        String moved = "https://" + host;
        assertNoConnectionRowWhileTheWriterWaits(
                Objects.requireNonNull(source.getId()),
                () -> connectionSettings
                        .update(
                                workspaceId,
                                IntegrationKind.OUTLINE,
                                config -> new OutlineConfig(moved, "outline-team"))
                        .orElseThrow());
        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.OUTLINE, moved))
                .isPresent();
    }

    /** Runs the writer while an erasure holds the copy fence, and locks the connection row while the writer waits. */
    @SuppressWarnings("try")
    private void assertNoConnectionRowWhileTheWriterWaits(long connectionId, Supplier<Connection> write)
            throws Exception {
        var writerPid = new AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Connection> writer;
            try (var admission = copies.erase()) {
                writer = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                    writerPid.set(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    return write.get();
                }));
                await().atMost(Duration.ofSeconds(10))
                        .until(() -> writerPid.get() != 0
                                && Boolean.TRUE.equals(jdbc.queryForObject(
                                        "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE pid=? AND"
                                                + " wait_event='advisory')",
                                        Boolean.class,
                                        writerPid.get())));
                assertThat(jdbc.queryForObject(
                                "SELECT id FROM connection WHERE id=? FOR UPDATE NOWAIT", Long.class, connectionId))
                        .as("the waiting writer holds no lock on the connection row")
                        .isEqualTo(connectionId);
            }
            assertThat(writer).succeedsWithin(Duration.ofSeconds(10));
        }
    }

    @Test
    void shouldKeepScmSourceOwnershipScopedWhileComparingEquivalentProviderOrigins() {
        databaseTestUtils.cleanDatabase();
        String host = UUID.randomUUID() + ".example.test";
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://" + host));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "not-an-identity", provider));
        var first = activate(
                IntegrationKind.GITLAB,
                new GitLabConfig("HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/", 42L, null));
        var second = activate(IntegrationKind.GITLAB, new GitLabConfig("https://" + host + ":8443", 42L, null));
        var seed = new SchemaRowSeeder(jdbc);
        seed.insert(
                "gitlab.project",
                Map.of(
                        "id",
                        812501L,
                        "provider_id",
                        provider.getId(),
                        "native_id",
                        812501L,
                        "path_with_namespace",
                        "team/source"));
        for (var c : List.of(first, second))
            seed.insert(
                    "gitlab.connected_project",
                    Map.of(
                            "id",
                            812510L + c.getWorkspaceId(),
                            "native_id",
                            812501L,
                            "workspace_id",
                            c.getWorkspaceId(),
                            "connection_id",
                            c.getId(),
                            "provider_id",
                            Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT provider_id FROM active_connection WHERE kind IN ('GITHUB','GITLAB') AND workspace_id=? AND connection_id=?",
                                    Long.class,
                                    c.getWorkspaceId(),
                                    c.getId())),
                            "path_with_namespace",
                            "team/source",
                            "generated_paths",
                            "[]"));
        seed.insert(
                "gitlab.issue",
                Map.of(
                        "id",
                        812502L,
                        "provider_id",
                        provider.getId(),
                        "native_id",
                        812502L,
                        "project_id",
                        812501L,
                        "author_id",
                        target.getId(),
                        "iid",
                        12,
                        "state",
                        "opened"));
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), "42", "");
        assertThat(sources.isSuppressed(first.getWorkspaceId(), "scm.issue", 812502L))
                .isTrue();
        assertThat(sources.isSuppressed(second.getWorkspaceId(), "scm.issue", 812502L))
                .isFalse();
    }

    /** Each GitLab server counts its users from one, so the same number names another person at each of them. */
    @Test
    void shouldEraseThePersonOfOneServerAndThenTheOneOfTheOther() {
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("two-servers-" + UUID.randomUUID()));
        var seed = new SchemaRowSeeder(jdbc);
        var providerIds = new ArrayList<Long>();
        var issueIds = new ArrayList<Long>();
        for (long number : List.of(1L, 2L)) {
            String url = "https://server-" + number + "-" + UUID.randomUUID() + ".example.test";
            var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, url));
            var source = activate(connections.saveAndFlush(
                    new Connection(workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(url, 42L, null))));
            long providerId = Objects.requireNonNull(provider.getId());
            var author = users.saveAndFlush(TestUserFactory.createUser(42L, "same-name", provider));
            long row = 812_600_000L + author.getId();
            seed.insert(
                    "gitlab.project",
                    Map.of(
                            "id",
                            row,
                            "provider_id",
                            providerId,
                            "native_id",
                            7L,
                            "path_with_namespace",
                            "team/source"));
            seed.insert(
                    "gitlab.connected_project",
                    Map.of(
                            "id",
                            row,
                            "native_id",
                            7L,
                            "workspace_id",
                            workspace.getId(),
                            "connection_id",
                            source.getId(),
                            "provider_id",
                            providerId,
                            "path_with_namespace",
                            "team/source",
                            "generated_paths",
                            "[]"));
            seed.insert(
                    "gitlab.issue",
                    Map.of(
                            "id",
                            row,
                            "provider_id",
                            providerId,
                            "native_id",
                            8L,
                            "project_id",
                            row,
                            "author_id",
                            author.getId(),
                            "iid",
                            12,
                            "state",
                            "opened"));
            providerIds.add(providerId);
            issueIds.add(row);
        }

        databaseTestUtils.erase(providerIds.getFirst(), "42", "");
        assertThat(sources.isSuppressed(workspace.getId(), "scm.issue", issueIds.getFirst()))
                .isTrue();
        assertThat(sources.isSuppressed(workspace.getId(), "scm.issue", issueIds.getLast()))
                .isFalse();

        databaseTestUtils.erase(providerIds.getLast(), "42", "");
        assertThat(sources.isSuppressed(workspace.getId(), "scm.issue", issueIds.getLast()))
                .isTrue();
    }

    @Test
    void shouldRegisterAndEraseAnOutlineOnlyPersonAndMatchANewEquivalentConnection() {
        databaseTestUtils.cleanDatabase();
        String host = UUID.randomUUID() + ".example.test";
        String sourceUrl = "HTTPS://" + host.toUpperCase(Locale.ROOT) + ":443/";
        assertThat(providers.findByTypeAndServerUrl(IdentityProviderType.OUTLINE, sourceUrl))
                .isEmpty();
        var first = activate(IntegrationKind.OUTLINE, new OutlineConfig(sourceUrl, "outline-team"));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, sourceUrl)
                .orElseThrow();
        var target = document(first, "native-42", "Source-private-canary");
        var exact =
                new PersonIdentity(Objects.requireNonNull(provider.getId()), "native-42", first.getProviderAccountId());
        var scope = resolver.resolve(null, List.of(exact));
        assertThat(scope.accountId()).isNull();
        assertThat(scope.outlineDocumentIds()).containsExactly(target.getId());
        var admin = new Account("Administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var preview = persons.preview(adminId, null, List.of(exact));
        // A document that the person created is their own work: the export carries its title and body.
        assertThat(PersonDataBundles.of(
                                exportRunner,
                                persons,
                                transactions,
                                preview.request().getId())
                        .path("stores")
                        .path("outline_document"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("title").asString()).isEqualTo("Source document");
                    assertThat(row.path("body_markdown").asString()).isEqualTo("Source-private-canary");
                });
        persons.requestErasure(preview.request().getId(), adminId, true, false);
        persons.run(preview.request().getId());
        assertThat(persons.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        // The document is the team's: the erasure takes the person off it and keeps its words.
        assertThat(documents.findById(target.getId()).orElseThrow()).satisfies(document -> {
            assertThat(document.getCreatedBySubject()).isNull();
            assertThat(document.getBodyMarkdown()).isEqualTo("Source-private-canary");
        });

        var second = activate(IntegrationKind.OUTLINE, new OutlineConfig("https://" + host, "outline-team"));
        var mirrored = document(second, "native-42", "needle needle needle");
        var other = document(second, "native-84", "needle");
        long workspaceId = second.getWorkspaceId();
        var restricted = new ItemRef(
                workspaceId, Objects.requireNonNull(mirrored.getItemId()), DocumentEvents.DOCUMENT, second.getId());
        var allowed = new ItemRef(
                workspaceId, Objects.requireNonNull(other.getItemId()), DocumentEvents.DOCUMENT, second.getId());
        assertThat(sources.cause(restricted)).isEqualTo(SourceSuppression.PERSON_RESTRICTED);
        assertThat(sources.cause(allowed)).isEqualTo(SourceSuppression.NONE);
        assertThat(documents.findByWorkspaceIdAndIdForProjection(
                        workspaceId, outlineSources.active(workspaceId).getFirst(), mirrored.getId()))
                .map(OutlineDocument::getId)
                .contains(mirrored.getId());
        assertThat(documents.findById(mirrored.getId()).orElseThrow().getBodyMarkdown())
                .isEqualTo("needle needle needle");
    }

    @Test
    void shouldRegisterSlackWithoutAnyFederatedAccountAndKeepAnotherTeamSeparate() {
        databaseTestUtils.cleanDatabase();
        var first = activate(IntegrationKind.SLACK, new SlackConfig("T1", "not-an-identity", null));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow();
        var scope = resolver.resolve(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "U42", "T1")));
        assertThat(scope.accountId()).isNull();
        assertThat(scope.identities()).containsExactly(new PersonIdentity(provider.getId(), "U42", "T1"));
        assertThat(first.getState()).isEqualTo(ConnectionState.ACTIVE);
        var admin = new Account("Administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var preview = persons.preview(adminId, null, scope.identities());
        persons.requestErasure(preview.request().getId(), adminId, true, false);
        persons.run(preview.request().getId());
        assertThat(persons.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(removals.isRemoved(provider.getId(), "U42", "T1")).isTrue();
        assertThat(removals.isRemoved(provider.getId(), "U42", "T2")).isFalse();
    }

    @Test
    void aConnectionWithoutAnAddressCannotBecomeAnActiveSource() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("source-" + UUID.randomUUID()));
        var row = connections.saveAndFlush(
                new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(null, "team")));
        assertThatThrownBy(() -> activate(row))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exact provider instance");
        assertThat(connections
                        .findByIdAndWorkspaceId(row.getId(), workspace.getId())
                        .orElseThrow()
                        .getState())
                .isEqualTo(ConnectionState.DISCONNECTED);
    }

    private Connection activate(IntegrationKind kind, ConnectionConfig config) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("source-" + UUID.randomUUID()));
        var connection = connections.saveAndFlush(new Connection(workspace.getId(), kind, config));
        return activate(connection);
    }

    private Connection activate(Connection connection) {
        return ConnectionFixtures.connect(connectionLifecycle, connection);
    }

    private OutlineDocument document(Connection connection, String nativeSubject, String body) {
        var doc = new OutlineDocument();
        doc.setWorkspaceId(connection.getWorkspaceId());
        doc.setConnectionId(Objects.requireNonNull(connection.getId()));
        doc.setDocumentId(UUID.randomUUID().toString());
        doc.setItemId(WorkFixtures.supply(
                        doc.getWorkspaceId(), doc.getConnectionId(), DocumentEvents.DOCUMENT, doc.getDocumentId(), null)
                .itemId());
        doc.setCollectionId(UUID.randomUUID().toString());
        doc.setCreatedBySubject(nativeSubject);
        doc.setTitle("Source document");
        doc.setBodyMarkdown(body);
        doc.setOutlineCreatedAt(Instant.now());
        return documents.saveAndFlush(doc);
    }
}
