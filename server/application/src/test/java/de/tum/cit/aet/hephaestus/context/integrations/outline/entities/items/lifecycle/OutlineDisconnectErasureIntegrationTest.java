package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataKeptException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.OutlineCollectionAdminService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorTransactions;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.context.sync.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** An Outline disconnect ends the access first. Then each owner erases its rows in its own transaction. */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineDisconnectErasureIntegrationTest extends BaseIntegrationTest {
    private static final String BLOCK = "test_block_outline_disconnect";
    private static final String COLLECTION = "handbook-collection";

    @Autowired
    private ProviderEventStore inbox;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private Outline access;

    @Autowired
    private OutlineMirrorTransactions mirror;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private OutlineCollectionRepository collections;

    @Autowired
    private OutlineCollectionAdminService admin;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    // A fixture changes the schema as its owner: the application role cannot.
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    private Scenario pullRequest;
    private long workspaceId;
    private Connection connection;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        pullRequest = data.scenario(new ItemKind(ItemKind.GITHUB_PULL_REQUEST), DefinitionTestFixtures.definition());
        workspaceId = pullRequest.workspace().getId();
        connection = connect("https://docs.example.test", "team-9");
    }

    private Connection connect(String serverUrl, String team) {
        var outline = ConnectionFixtures.outline(workspaceId, serverUrl, team);
        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        outline.setCredentials(new BearerToken("outline-token", null), credentials);
        var connected = connections.saveAndFlush(outline);
        collection(connected);
        return connected;
    }

    private void collection(Connection connected) {
        var collection = new OutlineCollection();
        collection.setWorkspaceId(workspaceId);
        collection.setConnectionId(connected.getId());
        collection.setCollectionId(COLLECTION);
        collection.setName("Handbook");
        collection.setState(OutlineCollection.MirrorState.ENABLED);
        collection.setSyncStatus(OutlineCollection.SyncStatus.COMPLETE);
        databaseTestUtils.saveInWorkspace(workspaceId, collections, collection);
    }

    private String registration() {
        return stored(COLLECTION).getId().toString();
    }

    private OutlineCollection stored(String collection) {
        return inWorkspace(() -> collections
                .findByWorkspaceIdAndConnectionIdAndCollectionId(workspaceId, connection.getId(), collection)
                .orElseThrow());
    }

    /** A disconnect and the sweeper select the workspace themselves. Only the direct reads of this test need it. */
    private <T> T inWorkspace(Supplier<T> read) {
        return OrganizationJobs.workspace(workspaceId).call(read::get);
    }

    @AfterEach
    void dropBlocker() {
        schemaOwner.execute("DROP TRIGGER IF EXISTS " + BLOCK + " ON outline.collection");
        schemaOwner.execute("DROP FUNCTION IF EXISTS " + BLOCK + "()");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishDisconnectWhenAnAdminPausesOrRemovesTheCollectionFirst(boolean remove) throws Exception {
        var registration = registration();
        var edit = inWorkspace(() -> HeldTransaction.holdIn(transactions, jdbc, () -> {
            if (remove) admin.delete(workspaceId, connection.getId(), COLLECTION, registration);
            else admin.updateState(workspaceId, connection.getId(), COLLECTION, OutlineCollection.MirrorState.PAUSED);
            collections.flush();
        }));
        var ending = CompletableFuture.runAsync(OrganizationJobs.capture(this::disconnect));
        edit.commitAfter(ending, () -> assertThat(ending).isNotDone());
        ending.get(30, TimeUnit.SECONDS);

        assertThat(reloaded().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(rows("outline.collection")).isZero();
    }

    @Test
    void shouldEraseTheDocumentsAndTheirResultsAndKeepTheResultsOfOtherWork() {
        long failed = StoredEventHandling.leased(inbox, jdbc, workspaceId, "outline.subscription.documents~update");
        assertThat(inbox.dead(failed, 1, "Failure", Duration.ZERO)).isTrue();
        ReviewCheck onDocument = checkOn(document("handbook"));
        ReviewCheck onPullRequest = data.check(pullRequest, CheckOutcome.NOT_MET, Instant.now());

        disconnect();

        assertThat(fixtureRows.queryForMap(
                        "SELECT state, octet_length(payload) AS bytes FROM provider_event WHERE workspace_id = ? AND id = ?",
                        workspaceId,
                        failed))
                .containsEntry("state", "DONE")
                .containsEntry("bytes", 0);
        assertThat(rows("outline.document")).isZero();
        assertThat(rows("outline.collection")).isZero();
        assertThat(exists(onDocument)).isFalse();
        assertThat(exists(onPullRequest)).isTrue();
        assertThat(reloaded().getState()).isEqualTo(ConnectionState.DISCONNECTED);
    }

    /** Another Outline can use the same numbers, so only the connection tells the two copies apart. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheSameDocumentOfTheOtherConnection(boolean endsTheSecond) {
        var first = connection;
        var second = connect("https://docs.example.org", "team-10");
        long atFirst = document(first, "handbook", "same-document");
        long atSecond = document(second, "handbook", "same-document");
        ReviewCheck ofFirst = checkOn(atFirst);
        ReviewCheck ofSecond = checkOn(atSecond);
        connection = endsTheSecond ? second : first;
        var kept = endsTheSecond ? first : second;

        disconnect();

        assertThat(reloaded().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connections.findById(kept.getId()).orElseThrow().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(storedDocuments())
                .singleElement()
                .extracting(OutlineDocument::getId, OutlineDocument::getConnectionId, OutlineDocument::getBodyMarkdown)
                .containsExactly(endsTheSecond ? atFirst : atSecond, kept.getId(), "The handbook document.");
        assertThat(inWorkspace(() -> collections.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId)))
                .singleElement()
                .extracting(OutlineCollection::getConnectionId)
                .isEqualTo(kept.getId());
        assertThat(exists(endsTheSecond ? ofSecond : ofFirst)).isFalse();
        assertThat(exists(endsTheSecond ? ofFirst : ofSecond)).isTrue();
        assertThat(access.access(workspaceId, kept.getId())).isPresent();

        // The same Outline comes back on its own row, beside the other one.
        ConnectionFixtures.connect(connectionLifecycle, reloaded());
        assertThat(access.active(workspaceId)).hasSize(2);
    }

    @Test
    void shouldEraseOnlyTheRowsOfTheEndedConnectionAfterAnotherServerWasConnected() {
        long former = document(connection, "former", "same-document");
        ReviewCheck ofFormer = checkOn(former);
        feedbackOn(ofFormer);
        ConnectionFixtures.removeAndKeepData(connection, Instant.now().minusSeconds(60));
        connection = connections.saveAndFlush(connection);
        var fresh = ConnectionFixtures.outline(workspaceId, "https://docs.example.org", "team-10");
        fresh.setCredentials(new BearerToken("outline-token", null), credentials);
        var current = ConnectionFixtures.connect(connectionLifecycle, connections.saveAndFlush(fresh));
        collection(current);
        long kept = document(current, "current", "same-document");
        ReviewCheck ofCurrent = checkOn(kept);
        UUID feedback = feedbackOn(ofCurrent);
        assertThat(inWorkspace(() -> documents.existsById(former))).isTrue();

        sweeper.sweepNow();

        assertThat(reloaded().getEraseAfter()).isNull();
        assertThat(storedDocuments()).extracting(OutlineDocument::getId).containsExactly(kept);
        assertThat(inWorkspace(() -> collections.findByWorkspaceIdOrderByCreatedAtAsc(workspaceId)))
                .extracting(OutlineCollection::getConnectionId)
                .containsExactly(current.getId());
        assertThat(exists(ofFormer)).isFalse();
        assertThat(exists(ofCurrent)).isTrue();
        assertThat(fixtureRows.queryForList("SELECT id FROM feedback WHERE workspace_id = ?", UUID.class, workspaceId))
                .containsExactly(feedback);
        assertThat(access.access(workspaceId, current.getId())).isPresent();
    }

    /** The check names the kind of its item, so it goes also when the document that it came from is gone. */
    @Test
    void shouldEraseAResultWhoseDocumentIsNoLongerMirrored() {
        ReviewCheck orphaned = data.check(
                data.onOtherWork(pullRequest, DocumentEvents.DOCUMENT, 4711L, connection.getId()),
                CheckOutcome.NOT_MET,
                Instant.now());

        disconnect();

        assertThat(exists(orphaned)).isFalse();
    }

    @Test
    void shouldKeepTheErasureOfTheResultsAndEraseTheRestLaterWhenTheLastErasureFails() {
        var collection = stored(COLLECTION);
        collection.recordAccess(collection.selection(), collections.databaseNow(), "read");
        databaseTestUtils.saveInWorkspace(workspaceId, collections, collection);
        ReviewCheck onDocument = checkOn(document("handbook"));
        schemaOwner.execute("CREATE FUNCTION " + BLOCK
                + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'disconnect blocked'; END $$");
        schemaOwner.execute("CREATE TRIGGER " + BLOCK + " BEFORE DELETE ON outline.collection FOR EACH ROW"
                + " WHEN (OLD.workspace_id = " + workspaceId + ") EXECUTE FUNCTION " + BLOCK + "()");

        assertThatThrownBy(this::disconnect).isInstanceOf(DataAccessException.class);

        assertThat(reloaded().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(reloaded().getEraseAfter()).isBeforeOrEqualTo(Instant.now());
        assertThat(exists(onDocument)).isFalse();
        assertThat(rows("outline.document")).isOne();
        assertThat(inWorkspace(() -> collections.findByWorkspaceIdAndConnectionId(workspaceId, connection.getId())))
                .singleElement()
                .satisfies(kept -> {
                    assertThat(kept.getPermission()).isNull();
                    assertThat(kept.getReadersSyncedAt()).isNull();
                });
        assertThat(facts()).containsExactly("CONNECTION_REMOVED");
        assertThatThrownBy(() -> ConnectionFixtures.connect(connectionLifecycle, reloaded()))
                .isInstanceOf(ConnectionDataKeptException.class);

        dropBlocker();
        sweeper.sweepNow();

        assertThat(rows("outline.document")).isZero();
        assertThat(rows("outline.collection")).isZero();
        assertThat(reloaded().getEraseAfter()).isNull();
        assertThat(facts()).containsExactly("CONNECTION_REMOVED", "CONNECTION_ERASED");
        ConnectionFixtures.connect(connectionLifecycle, reloaded());
        assertThat(reloaded().getState()).isEqualTo(ConnectionState.ACTIVE);
    }

    private List<String> facts() {
        return fixtureRows
                .queryForList(
                        "SELECT kind FROM privacy_journal WHERE refs->>'connectionId'=? ORDER BY id",
                        String.class,
                        Long.toString(connection.getId()))
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** A sync read the document from Outline before the disconnect and writes it after the disconnect committed. */
    @Test
    void shouldWriteNoDocumentWhenTheWholeDisconnectRunsBeforeTheWrite() {
        var grant = access.access(workspaceId, connection.getId()).orElseThrow();
        var sync = requests.request(
                        new SyncJobRequest(
                                workspaceId,
                                connection.getId(),
                                IntegrationKind.OUTLINE,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.SCHEDULED,
                                null),
                        null)
                .orElseThrow();

        assertThatThrownBy(() -> inWorkspace(() -> mirror.upsertDocument(
                        grant,
                        "late",
                        null,
                        document -> {
                            document.setCollectionId(COLLECTION);
                            document.setTitle("Late");
                            document.setBodyMarkdown("Read before the disconnect.");
                            try {
                                CompletableFuture.runAsync(OrganizationJobs.capture(this::disconnect))
                                        .get(30, TimeUnit.SECONDS);
                            } catch (Exception failure) {
                                throw new IllegalStateException(failure);
                            }
                        },
                        EventSteps.untracked())))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(reloaded().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(rows("outline.document")).isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT status FROM sync_job WHERE workspace_id = ? AND id = ?",
                        String.class,
                        workspaceId,
                        sync.getId()))
                .isEqualTo("CANCELLED");
    }

    private void disconnect() {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                reloaded(),
                Cause.byAccount(
                        "DISCONNECT",
                        "ADMIN",
                        pullRequest.account().getId(),
                        UUID.randomUUID().toString(),
                        null),
                strategies.stream()
                        .filter(strategy -> IntegrationKind.OUTLINE.equals(strategy.kind()))
                        .findFirst()
                        .orElseThrow());
    }

    private Connection reloaded() {
        return connections
                .findByIdAndWorkspaceId(connection.getId(), workspaceId)
                .orElseThrow();
    }

    private List<OutlineDocument> storedDocuments() {
        return inWorkspace(() -> documents.findByWorkspaceId(workspaceId));
    }

    private long document(String title) {
        return document(connection, title, UUID.randomUUID().toString());
    }

    private long document(Connection connection, String title, String documentId) {
        var document = new OutlineDocument();
        document.setWorkspaceId(workspaceId);
        document.setConnectionId(connection.getId());
        document.setDocumentId(documentId);
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        DocumentEvents.DOCUMENT,
                        document.getDocumentId(),
                        null)
                .itemId());
        document.setCollectionId(COLLECTION);
        document.setTitle(title);
        document.setBodyMarkdown("The " + title + " document.");
        return databaseTestUtils
                .saveInWorkspace(workspaceId, documents, document)
                .getId();
    }

    private ReviewCheck checkOn(long documentId) {
        var document = inWorkspace(
                () -> documents.findByWorkspaceIdAndId(workspaceId, documentId).orElseThrow());
        var item = items.findByIdAndWorkspaceId(Objects.requireNonNull(document.getItemId()), workspaceId)
                .orElseThrow();
        return data.check(
                new Scenario(pullRequest.workspace(), pullRequest.account(), pullRequest.practice(), item),
                CheckOutcome.NOT_MET,
                Instant.now());
    }

    private UUID feedbackOn(ReviewCheck check) {
        var id = UUID.randomUUID();
        fixtureRows.update("""
                INSERT INTO feedback (id, workspace_id, review_id, item_id, item_kind, person_account_id, destination, state,
                    body, created_at)
                SELECT ?, r.workspace_id, r.review_id, r.item_id, i.kind, r.about_account_id, 'PRACTICE_PAGE', 'READY',
                    'Name the owner of the runbook.', now()
                FROM review_check r JOIN item i ON i.id = r.item_id AND i.workspace_id = r.workspace_id WHERE r.id = ?
                """, id, check.getId());
        fixtureRows.update("""
                INSERT INTO text_source (id, workspace_id, feedback_id, check_id, person_account_id, ordinal)
                SELECT ?, workspace_id, ?, id, about_account_id, 0 FROM review_check WHERE id = ?
                """, UUID.randomUUID(), id, check.getId());
        return id;
    }

    private boolean exists(ReviewCheck check) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM review_check WHERE id = ?)", Boolean.class, check.getId()));
    }

    private long rows(String table) {
        return inWorkspace(() -> Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, workspaceId)));
    }
}
