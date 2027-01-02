package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.LimitWaits;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineResponse;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineNavigationNode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.OutlineProperties;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity.OutlineAuthors;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Feeds the same real {@code documents.list} + {@code collections.documents} fixtures used by {@code
 * OutlineApiFixtureDeserializationTest} through {@link OutlineDocumentSyncService#syncWorkspace} and
 * pins the full upsert mapping against real wire data: slug derived from the real {@code url}, real
 * timestamps, real author/collaborator ids and names, and a parent/child relationship carried by an
 * actual nested collection tree. This catches mapping bugs ({@code @JsonProperty} typos, wrong nesting
 * precedence, slug derivation errors) that {@link OutlineDocumentSyncServiceTest}'s hand-built {@code
 * Meta} records cannot, since those are shaped to already match the code rather than the real payload.
 */
class OutlineDocumentSyncFixtureMappingTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    private static final long CONNECTION = 7L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final Access REF = OutlineClientFixture.access(
            WORKSPACE, "team-1", SERVER_URL, new ConnectionFencingToken(CONNECTION, IntegrationKind.OUTLINE, 3L, 7L));

    /** Real ids captured live — the "Engineering Docs" collection and the two fixture-capture documents. */
    private static final String COLLECTION_ID = "fbe68839-b131-44e2-bb93-0bc533d39193";

    private static final String PARENT_DOC_ID = "7d11d73d-1b36-43e3-9f31-b43e98c69b5b";
    private static final String CHILD_DOC_ID = "cec98e59-623c-4392-a343-6e96b0995e51";
    private static final String ADMIN_SUBJECT = "99bdd8e2-176a-42fa-ba0c-4f9c4ce6caa9";
    private static final String ADMIN_NAME = "Jordan Admin";

    // The exact tolerant policy the running Outline client uses (unknown fields + unknown enum values),
    // so the fixture round-trip exercises production deserialization, not a lax bespoke mapper.
    private static final JsonMapper MAPPER =
            OutlineClientConfig.tolerantMapper(JsonMapper.builder().build());

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();

    @Mock
    private ConnectionLocks locks;

    @Mock
    private OutlineApiClient outlineApiClient;

    @Mock
    private OutlineDocumentRepository documentRepository;

    @Mock
    private OutlineCollectionRepository collectionRepository;

    private final AtomicLong mirrorIds = new AtomicLong();
    private OutlineCollection collection;

    private OutlineDocumentSyncService service() {
        OutlineProperties properties = new OutlineProperties(new OutlineProperties.Sync(100), Duration.ofDays(30));
        OutlineAuthors people = mock(OutlineAuthors.class);
        // Every collection these tests write into is registered.
        lenient()
                .when(collectionRepository.shareForWrite(anyLong(), anyLong(), anyString(), eq(false)))
                .thenReturn(Optional.of(1L));
        var access = new OutlineConnectionResolver(
                workspaces.query(),
                workspaces,
                new OutlineOriginPolicy(Set.of(SERVER_URL)),
                mock(ConnectionProblemRecorder.class));
        var imports = mock(ItemImports.class);
        lenient()
                .when(imports.supply(any(), any(), eq(DocumentEvents.DOCUMENT), anyString(), Mockito.isNull()))
                .thenAnswer(
                        _ -> new ItemRef(WORKSPACE, mirrorIds.incrementAndGet(), DocumentEvents.DOCUMENT, CONNECTION));
        OutlineMirrorWriter mirrorWriter = new OutlineMirrorWriter(new OutlineMirrorTransactions(
                mock(ApplicationEventPublisher.class),
                OutlineClientFixture.sources(access),
                imports,
                mock(),
                mock(),
                locks,
                mock(SyncRunFence.class),
                documentRepository,
                collectionRepository,
                people,
                mock(OutlineDocumentErasure.class),
                mock(StoredEvents.class),
                mock(OutlineMembershipRepository.class)));
        OutlineMirrorRetentionService retention = new OutlineMirrorRetentionService(mirrorWriter);
        var content = Mockito.spy(OutlineClientFixture.content(access, outlineApiClient));
        lenient()
                .doReturn(Optional.of(new OutlineContent.CollectionAccess(List.of(), List.of())))
                .when(content)
                .collectionAccess(any(), anyString(), any());
        lenient().doReturn(List.of()).when(content).listDocumentUsers(any(), anyString(), any(), any());
        var memberships = mock(OutlineMembershipSync.class);
        lenient().when(memberships.store(any(), any(), any(), any(), any())).thenReturn(Optional.of(Set.of()));
        return new OutlineDocumentSyncService(
                OutlineClientFixture.sources(access),
                content,
                new OutlineDeletionSweep(content, collectionRepository, retention),
                documentRepository,
                collectionRepository,
                properties,
                mirrorWriter,
                retention,
                mock(OutlineDocumentAccessSync.class),
                memberships);
    }

    @BeforeEach
    void setUp() throws IOException {
        lenient().when(collectionRepository.databaseNow()).thenReturn(Instant.parse("2026-02-01T00:00:00Z"));
        lenient()
                .when(locks.tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(true);
        lenient()
                .when(locks.share(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(true);
        lenient()
                .when(locks.hold(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(Optional.of(new LockedConnection(ConnectionFencingToken.from(REF.grant()), 1L)));

        workspaces.connect(OutlineClientFixture.connection(REF), "token");
        lenient()
                .when(documentRepository.findSnapshotsByWorkspaceIdAndConnectionId(WORKSPACE, CONNECTION))
                .thenReturn(List.of());
        lenient().when(documentRepository.saveAndFlush(any())).thenAnswer(inv -> {
            OutlineDocument row = inv.getArgument(0);
            if (row.getId() == null) row.setId(mirrorIds.incrementAndGet());
            return row;
        });
        lenient().when(collectionRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        collection = new OutlineCollection();
        collection.setId(55L);
        collection.setWorkspaceId(WORKSPACE);
        collection.setConnectionId(CONNECTION);
        collection.setCollectionId(COLLECTION_ID);
        collection.setState(MirrorState.ENABLED);
        collection.setSyncStatus(SyncStatus.PENDING);
        lenient()
                .when(collectionRepository.findForSync(WORKSPACE, CONNECTION, MirrorState.ENABLED))
                .thenReturn(List.of(collection));
        lenient()
                .when(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(WORKSPACE))
                .thenReturn(List.of(collection));
        // The bookkeeping write re-reads the registry row inside its own transaction.
        lenient()
                .when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WORKSPACE, CONNECTION, COLLECTION_ID))
                .thenReturn(Optional.of(collection));
        lenient()
                .when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                        WORKSPACE, CONNECTION, COLLECTION_ID))
                .thenReturn(Optional.of(collection));

        OutlineResponse<List<OutlineCollectionModel>> collectionsList =
                readFixture("/integrations/outline/api/collections.list.json", new TypeReference<>() {});
        assertNotNull(collectionsList.data());
        OutlineCollectionModel engineeringDocs = collectionsList.data().stream()
                .filter(c -> COLLECTION_ID.equals(c.getId()))
                .findFirst()
                .orElseThrow();
        lenient()
                .when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                .thenReturn(List.of(engineeringDocs));

        OutlineResponse<List<OutlineDocumentModel>> documentsList =
                readFixture("/integrations/outline/api/documents.list.json", new TypeReference<>() {});
        lenient()
                .when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(documentsList.data());

        OutlineResponse<List<OutlineNavigationNode>> tree =
                readFixture("/integrations/outline/api/collections.documents.json", new TypeReference<>() {});
        lenient()
                .when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID))
                .thenReturn(tree.data());
    }

    @Test
    void syncWorkspace_mapsTheRealParentDocument_slugTimestampsAndAuthor() {
        service().syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        OutlineDocument parent = savedDocument(PARENT_DOC_ID);
        assertThat(parent.getCollectionId()).isEqualTo(COLLECTION_ID);
        assertThat(parent.getTitle()).isEqualTo("Fixture Capture Doc Renamed");
        // Slug is the trailing segment of the real Outline url, not the bare urlId.
        assertThat(parent.getSlug()).isEqualTo("fixture-capture-doc-renamed-JpRHHJuY8M");
        assertThat(parent.getParentDocumentId()).isNull();
        assertThat(parent.getOutlineCreatedAt()).isEqualTo(Instant.parse("2026-07-11T05:23:17.240Z"));
        assertThat(parent.getOutlineUpdatedAt()).isEqualTo(Instant.parse("2026-07-11T05:23:18.441Z"));
        assertThat(parent.getOutlineRevision()).isEqualTo(4L);
        assertThat(parent.getPublishedAt()).isEqualTo(Instant.parse("2026-07-11T05:23:17.248Z"));
        assertThat(parent.getCreatedBySubject()).isEqualTo(ADMIN_SUBJECT);
        assertThat(parent.getCreatedByName()).isEqualTo(ADMIN_NAME);
        assertThat(parent.getUpdatedBySubject()).isEqualTo(ADMIN_SUBJECT);
        assertThat(parent.getCollaboratorSubjects()).contains(ADMIN_SUBJECT);
        assertThat(parent.getBodyMarkdown())
                .isEqualTo("# Fixture Capture Doc Renamed\n\nUpdated body for fixture capture (rename).");
    }

    @Test
    void syncWorkspace_mapsTheRealNestedChildDocument_parentIdAndSlugFromTheRealTree() {
        service().syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        OutlineDocument child = savedDocument(CHILD_DOC_ID);
        assertThat(child.getTitle()).isEqualTo("Fixture Capture Child 2");
        assertThat(child.getSlug()).isEqualTo("fixture-capture-child-2-OHQpaAib7z");
        // The parent id comes from the collections.documents nesting (the child sits under the parent's
        // node in the live tree), matching documents.list metadata's parentDocumentId.
        assertThat(child.getParentDocumentId()).isEqualTo(PARENT_DOC_ID);
        assertThat(child.getCollectionId()).isEqualTo(COLLECTION_ID);
        assertThat(child.getBodyMarkdown()).isEqualTo("# Fixture Capture Child 2\n\nSecond child doc body.");
    }

    @Test
    void shouldWithdrawAccessForASkippedCollectionUntilItAppearsAgain() throws IOException {
        OutlineResponse<List<OutlineCollectionModel>> catalog =
                readFixture("/integrations/outline/api/collections.list.json", new TypeReference<>() {});
        assertNotNull(catalog.data());
        String open = "d70d9f42-a1b5-49ae-89e3-030feaeefe62";
        collection.setCollectionId(open);
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(WORKSPACE, CONNECTION, open))
                .thenReturn(Optional.of(collection));
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.DELIVERY))
                .thenReturn(catalog.data())
                .thenReturn(List.of())
                .thenReturn(catalog.data());

        var sync = service();
        var committed = new HashSet<String>();
        var retry = mock(EventSteps.class);
        when(retry.claim(anyString())).thenAnswer(call -> committed.add(call.getArgument(0)));
        sync.refreshCollectionCatalog(REF, retry);
        assertThat(collection.getReadersSyncedAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));

        sync.refreshCollectionCatalog(REF, retry);
        assertThat(collection.getReadersSyncedAt()).isNull();
        assertThat(collection.getState()).isEqualTo(MirrorState.ENABLED);

        sync.refreshCollectionCatalog(REF, EventSteps.untracked());
        assertThat(collection.getReadersSyncedAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"archivedAt", "deletedAt"})
    void shouldWithdrawTeamAccessWhenTheCollectionIsNoLongerLive(String field) {
        var entry = MAPPER.readValue("""
            {"id":"%s", "permission":"read_write", "%s":"2026-01-01T00:00:00Z"}
            """.formatted(COLLECTION_ID, field), OutlineCollectionModel.class);
        assertNotNull(entry.getPermission());
        assertThat(entry.getPermission().getValue()).isEqualTo("read_write");
        collection.recordAccess(collection.selection(), Instant.EPOCH, "read");
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.DELIVERY))
                .thenReturn(List.of(entry));

        service().refreshCollectionCatalog(REF, EventSteps.untracked());

        assertThat(collection.getReadersSyncedAt()).isNull();
    }

    @Test
    void syncWorkspace_refreshesTheCollectionCatalogFieldsFromTheRealCollectionsListFixture() {
        collection.recordAccess(collection.selection(), Instant.EPOCH, "read");
        service().syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getName()).isEqualTo("Engineering Docs");
        assertThat(collection.getUrlId()).isEqualTo("j4Gxqv1NCn");
        assertThat(collection.getPermission()).isNull();
        assertThat(collection.getReadersSyncedAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));
        assertThat(collection.getReaderLifecycle()).isNull();
    }

    private OutlineDocument savedDocument(String documentId) {
        ArgumentCaptor<OutlineDocument> captor = ArgumentCaptor.forClass(OutlineDocument.class);
        verify(documentRepository, atLeastOnce()).saveAndFlush(captor.capture());
        return captor.getAllValues().stream()
                .filter(d -> documentId.equals(d.getDocumentId()))
                .reduce((first, second) -> second) // the last save wins (the export path saves once per doc)
                .orElseThrow(() -> new AssertionError("document " + documentId + " was never saved"));
    }

    private static <T> T readFixture(String classpath, TypeReference<T> type) throws IOException {
        try (InputStream in = OutlineDocumentSyncFixtureMappingTest.class.getResourceAsStream(classpath)) {
            assertThat(in).as("fixture %s must be on the classpath", classpath).isNotNull();
            return MAPPER.readValue(in.readAllBytes(), type);
        }
    }
}
