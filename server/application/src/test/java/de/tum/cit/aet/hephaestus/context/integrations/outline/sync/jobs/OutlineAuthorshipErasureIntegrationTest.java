package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.adapter.OutlineData;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * #5774: the Outline sync writes no field of a person under an erasure restriction: no subject and no name. The document
 * is the team's, so its title and words stay readable. Each case sends one export through the real mirror write, which
 * admits the document's people before it saves the row.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineAuthorshipErasureIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    private static final String SERVER = "https://outline-erasure.example.test";
    private static final String TEAM = "team-erasure";
    private static final String COLLECTION = "collection";

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private Outline outlineAccess;

    @Autowired
    private OutlineMirrorWriter mirror;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private OutlineData catalog;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private AccountRepository accounts;

    private Workspace workspace;
    private Connection connection;
    private long serverId;
    private String erased;

    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    @BeforeEach
    void setUp() {
        workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "outline-erased-" + UUID.randomUUID().toString().substring(0, 8)));
        var outline = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(SERVER, TEAM));

        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(outline);
        WorkFixtures.registerServer(workspace.getId(), connection.getId());
        var collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(connection.getId());
        collection.setCollectionId(COLLECTION);
        collection.setState(OutlineCollection.MirrorState.ENABLED);
        collection.setSyncStatus(OutlineCollection.SyncStatus.PENDING);
        databaseTestUtils.saveInWorkspace(workspace.getId(), collections, collection);
        serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, SERVER)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, SERVER)))
                .getId());
        erased = UUID.randomUUID().toString();
        restrict(erased);
    }

    /** A1: an erased creator with a name. Before, the write refused with 409 and the document never synced again. */
    @Test
    void shouldWriteNoFieldOfAnErasedCreatorAndKeepTheTeamsWords() {
        OutlineDocument row = export(erased, "Ada", other(), "Grace", List.of());

        assertThat(row.getCreatedBySubject()).isNull();
        assertThat(row.getCreatedByName()).isNull();
        assertTeamWords(row);
        assertThat(row.getUpdatedByName()).isEqualTo("Grace");
    }

    /** A2: an erased last editor. */
    @Test
    void shouldWriteNoFieldOfAnErasedEditorAndKeepTheTeamsWords() {
        String creator = other();
        OutlineDocument row = export(creator, "Ada", erased, "Grace", List.of());

        assertThat(row.getCreatedBySubject()).isEqualTo(creator);
        assertThat(row.getUpdatedBySubject()).isNull();
        assertThat(row.getUpdatedByName()).isNull();
        assertTeamWords(row);
    }

    /** A3: an erased collaborator; the other collaborators stay. */
    @Test
    void shouldWriteNoFieldOfAnErasedCollaboratorAndKeepTheTeamsWords() {
        String colleague = other();
        OutlineDocument row = export(other(), "Ada", other(), "Grace", List.of(erased, colleague));

        assertThat(row.getCollaboratorSubjects()).containsExactlyInAnyOrder(colleague);
        assertTeamWords(row);
    }

    /** A4: an erased creator without a name, whom the people registry never saw. */
    @Test
    void shouldWriteNoFieldOfAnErasedCreatorWithoutANameAndKeepTheTeamsWords() {
        OutlineDocument row = export(erased, null, null, null, List.of());

        assertThat(row.getCreatedBySubject()).isNull();
        assertTeamWords(row);
    }

    /** A5 and A7: a document of other people is written as it came. */
    @Test
    void shouldWriteADocumentOfOtherPeopleAsItCame() {
        String creator = other();
        OutlineDocument row = export(creator, "Ada", null, null, List.of(creator));

        assertThat(row.getCreatedBySubject()).isEqualTo(creator);
        assertThat(row.getCollaboratorSubjects()).containsExactlyInAnyOrder(creator);
        assertThat(row.getTitle()).isEqualTo("Release guide");
        assertThat(row.getBodyMarkdown()).isEqualTo("Tag the release, then publish it.");
        assertThat(row.getContentHash()).isEqualTo("hash");
    }

    /**
     * #5834: a disabled identity is no restriction, so the document keeps its author, and the write neither fails nor
     * enables the identity again. The next document of the pass is written too.
     */
    @Test
    void shouldWriteTheDocumentOfADisabledAuthorAndTheNextOne() {
        String disabled = other();
        long account =
                Objects.requireNonNull(accounts.saveAndFlush(new Account("Ada")).getId());
        jdbc.update(
                "INSERT INTO identity (account_id, server_id, provider_user_key, provider_team_id, linked_via, disabled_at)"
                        + " VALUES (?, ?, ?, ?, 'SIGN_IN', now())",
                account,
                serverId,
                disabled,
                TEAM);

        OutlineDocument row = export(disabled, "Ada", disabled, "Ada", List.of(disabled));
        String next = other();
        OutlineDocument following = export(next, "Grace", null, null, List.of());

        assertTeamWords(row);
        assertThat(row.getCreatedBySubject()).isEqualTo(disabled);
        assertTeamWords(following);
        assertThat(following.getCreatedBySubject()).isEqualTo(next);
        assertThat(jdbc.queryForObject(
                        "SELECT disabled_at IS NOT NULL FROM identity WHERE server_id = ? AND provider_user_key = ?",
                        Boolean.class,
                        serverId,
                        disabled))
                .isTrue();
    }

    /**
     * A6: an export while the person's erasure holds the write fence waits for it, then writes no field of the person.
     * Without the fence, it would write the person before the restriction exists.
     */
    @Test
    void shouldWaitForARunningErasureAndThenWriteNoFieldOfItsPerson() throws Exception {
        String late = other();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        CompletableFuture<Void> erasure =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    removals.holdForErasure(List.of(new PersonIdentity(serverId, late, TEAM)));
                    held.countDown();
                    await(release);
                    restrict(late);
                })));
        await(held);
        CompletableFuture<OutlineDocument> sync = CompletableFuture.supplyAsync(
                OrganizationJobs.captureSupplier(() -> export(late, "Ada", null, null, List.of())));
        awaitLockWait();
        assertThat(sync.isDone()).as("the export waits for the erasure's fence").isFalse();

        release.countDown();
        erasure.get(30, TimeUnit.SECONDS);
        OutlineDocument row = sync.get(30, TimeUnit.SECONDS);

        assertThat(row.getCreatedBySubject()).isNull();
        assertTeamWords(row);
    }

    /**
     * A6b: a sync write that read the row before an erasure step and saves after it fails its version check, because the
     * erasure bumps the version. The retry reads the erased row, so no erased column comes back, and the words stay.
     */
    @Test
    void shouldRetryOnTheErasedRowWhenAnErasureStepOverlapsASyncWrite() {
        String victim = other();
        OutlineDocument written = export(victim, "Ada", null, null, List.of());
        assertThat(written.getBodyMarkdown()).isNotNull();
        var store = catalog.contributors().stream()
                .filter(candidate -> candidate.store().equals("outline_document"))
                .findFirst()
                .orElseThrow();
        var person = new PersonScope(null, List.of(new PersonIdentity(serverId, victim, TEAM)), List.of());
        var organization = OrganizationJobs.requireCurrent();
        var erasedOnce = new AtomicBoolean();
        Instant archivedAt = Instant.now();

        mirror.updateDocument(
                outlineAccess.access(workspace.getId(), connection.getId()).orElseThrow(),
                written.getDocumentId(),
                null,
                doc -> {
                    if (erasedOnce.compareAndSet(false, true)) {
                        // Another transaction erases the row after this one read it.
                        // An erasure has the person as its owner and no workspace.
                        CompletableFuture.runAsync(() -> organization
                                        .bind()
                                        .run(() -> transactions.executeWithoutResult(status -> {
                                            owners.ofPerson(person.accountId(), person.identities());
                                            store.erase(store.select(person), person);
                                        })))
                                .join();
                    }
                    doc.setArchivedAt(archivedAt);
                },
                EventSteps.untracked());

        OutlineDocument row = documents
                .findByWorkspaceIdAndConnectionIdAndDocumentId(
                        workspace.getId(), connection.getId(), written.getDocumentId())
                .orElseThrow();
        assertThat(row.getArchivedAt()).isNotNull();
        assertThat(row.getCreatedBySubject()).isNull();
        assertThat(row.getCreatedByName()).isNull();
        assertTeamWords(row);
    }

    private void restrict(String subject) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind) VALUES (?,?,?,?,'ERASED')",
                UUID.randomUUID(),
                serverId,
                subject,
                TEAM);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("The latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    /** Waits until a backend waits on an advisory lock: the export behind the erasure's write fence. */
    private void awaitLockWait() {
        Awaitility.await()
                .atMost(Duration.ofSeconds(30))
                .until(() -> Objects.requireNonNullElse(
                                jdbc.queryForObject(
                                        "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                                + " AND wait_event_type = 'Lock' AND wait_event = 'advisory'"
                                                + " AND query LIKE '%pg_advisory_xact_lock%'",
                                        Integer.class),
                                0)
                        > 0);
    }

    private OutlineDocument export(
            @Nullable String creator,
            @Nullable String creatorName,
            @Nullable String editor,
            @Nullable String editorName,
            List<String> collaborators) {
        String documentId = UUID.randomUUID().toString();
        mirror.upsertDocument(
                outlineAccess.access(workspace.getId(), connection.getId()).orElseThrow(),
                documentId,
                Instant.now(),
                doc -> {
                    doc.setCollectionId(COLLECTION);
                    doc.setTitle("Release guide");
                    doc.setSlug("release-guide");
                    doc.setBodyMarkdown("Tag the release, then publish it.");
                    doc.setContentHash("hash");
                    doc.setCreatedBySubject(creator);
                    doc.setCreatedByName(creatorName);
                    doc.setUpdatedBySubject(editor);
                    doc.setUpdatedByName(editorName);
                    doc.setCollaboratorSubjects(collaborators);
                },
                EventSteps.untracked());
        return documents
                .findByWorkspaceIdAndConnectionIdAndDocumentId(workspace.getId(), connection.getId(), documentId)
                .orElseThrow();
    }

    private static String other() {
        return UUID.randomUUID().toString();
    }

    private static void assertTeamWords(OutlineDocument row) {
        assertThat(row.getTitle()).isEqualTo("Release guide");
        assertThat(row.getSlug()).isEqualTo("release-guide");
        assertThat(row.getBodyMarkdown()).isEqualTo("Tag the release, then publish it.");
        assertThat(row.getContentHash()).isEqualTo("hash");
    }
}
