package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.LockedConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ListingContract;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.ProviderTime;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.LimitWaits;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Resource;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Deletion;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.MirrorRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.OutlineProperties;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.identity.OutlineAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineMirrorRetentionService.Cleanup;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import reactor.core.publisher.Mono;

/**
 * Unit coverage for the sync paths a real-Postgres test cannot cheaply pin. The core invariant is
 * <em>no-wipe</em>: a pass that dies mid-way (429, revoked token) must leave already-mirrored documents
 * intact, because the alternative is silent, irreversible data loss.
 *
 * <p>{@link OutlineMirrorWriter}, {@link OutlineMirrorTransactions} and {@link OutlineMirrorRetentionService}
 * are the real production objects over mocked repositories, so the load-or-create + mutate + save +
 * retry-in-a-fresh-transaction shape is under test rather than stubbed — and so the tombstone and sweep
 * assertions below still run through the erasure code that ships, not a stub of it. The
 * {@code @Transactional} boundaries themselves need a container and are pinned by
 * {@code OutlineDocumentSyncIntegrationTest}.
 */
class OutlineDocumentSyncServiceTest extends BaseUnitTest implements ListingContract {

    private final AtomicLong mirrorIds = new AtomicLong();

    private static final long WORKSPACE = 42L;
    private static final long CONNECTION = 7L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final Access REF = OutlineClientFixture.access(
            WORKSPACE, "team-1", SERVER_URL, new ConnectionFencingToken(CONNECTION, IntegrationKind.OUTLINE, 3L, 7L));
    private static final String COLLECTION_ID = "col-1";
    private static final String COLLECTION_ID_B = "col-2";
    private static final Instant T1 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-02-01T00:00:00Z");

    /** A delivery that names only the document. */
    private static final OutlineDocumentNotice UNDATED = new OutlineDocumentNotice(null, null, null);

    private static OutlineDocumentNotice noticed(Instant updatedAt) {
        return new OutlineDocumentNotice(COLLECTION_ID, updatedAt, null);
    }

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();

    @Mock
    private ApplicationEventPublisher events;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private OutlineApiClient outlineApiClient;

    @Mock
    private OutlineDocumentRepository documentRepository;

    @Mock
    private OutlineCollectionRepository collectionRepository;

    @Mock
    private OutlineAuthors people;

    @Mock
    private OutlineDocumentErasure erasure;

    @Mock
    private StoredEvents inbox;

    private OutlineCollection collection;
    private OutlineContent content;

    @Mock
    private OutlineMembershipSync memberships;

    private OutlineDocumentSyncService service(int exportBudget) {
        var properties = new OutlineProperties(new OutlineProperties.Sync(exportBudget), Duration.ofDays(30));
        // Every collection these tests write into is registered.
        lenient()
                .when(collectionRepository.shareForWrite(anyLong(), anyLong(), anyString(), eq(false)))
                .thenReturn(Optional.of(1L));
        var access = access();
        OutlineMirrorWriter mirrorWriter = mirrorWriter(access);
        OutlineMirrorRetentionService retention = new OutlineMirrorRetentionService(mirrorWriter);
        lenient()
                .doReturn(Optional.of(new OutlineContent.CollectionAccess(List.of(), List.of())))
                .when(content)
                .collectionAccess(any(), anyString(), any());
        lenient().doReturn(List.of()).when(content).listDocumentUsers(any(), anyString(), any(), any());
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

    private OutlineConnectionResolver access() {
        return new OutlineConnectionResolver(
                workspaces.query(),
                workspaces,
                new OutlineOriginPolicy(Set.of(SERVER_URL)),
                mock(ConnectionProblemRecorder.class));
    }

    private OutlineMirrorWriter mirrorWriter(OutlineConnectionResolver access) {
        lenient()
                .when(collectionRepository.shareForWrite(WORKSPACE, CONNECTION, COLLECTION_ID, true))
                .thenAnswer(call -> collection.getState() == MirrorState.DELETED
                        ? Optional.of(collection.getId())
                        : Optional.empty());
        var imports = mock(ItemImports.class);
        lenient()
                .when(imports.supply(any(), any(), eq(DocumentEvents.DOCUMENT), anyString(), Mockito.isNull()))
                .thenAnswer(
                        _ -> new ItemRef(WORKSPACE, mirrorIds.incrementAndGet(), DocumentEvents.DOCUMENT, CONNECTION));
        return new OutlineMirrorWriter(new OutlineMirrorTransactions(
                events,
                OutlineClientFixture.sources(access),
                imports,
                mock(),
                mock(),
                locks,
                mock(SyncRunFence.class),
                documentRepository,
                collectionRepository,
                people,
                erasure,
                inbox,
                mock(OutlineMembershipRepository.class)));
    }

    @BeforeEach
    void setUp() {
        content = Mockito.spy(OutlineClientFixture.content(access(), outlineApiClient));
        lenient().when(collectionRepository.databaseNow()).thenReturn(T2);
        lenient()
                .when(locks.tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(true);
        lenient()
                .when(locks.share(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(true);
        lenient()
                .when(locks.shareStored(WORKSPACE, IntegrationKind.OUTLINE, REF.teamId()))
                .thenReturn(true);
        lenient()
                .when(locks.hold(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(Optional.of(new LockedConnection(ConnectionFencingToken.from(REF.grant()), 1L)));

        connected(ConnectionFencingToken.from(REF.grant()));
        lenient()
                .when(documentRepository.findSnapshotsByWorkspaceIdAndConnectionId(WORKSPACE, CONNECTION))
                .thenReturn(List.of());
        lenient()
                .when(documentRepository.saveAndFlush(any(OutlineDocument.class)))
                .thenAnswer(inv -> {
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
        lenient()
                .when(outlineApiClient.listCollections(eq(SERVER_URL), eq("token"), any(LimitWaits.class)))
                .thenReturn(List.of(OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", null, null, null)));
        lenient()
                .when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID))
                .thenReturn(List.of());
        lenient()
                .when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
    }

    private static OutlineDocumentModel meta(String id, Instant updatedAt) {
        return OutlineClientModels.document(
                id, null, id, T1, updatedAt, id, null, COLLECTION_ID, null, null, null, null);
    }

    private static OutlineDocumentModel metaWithUrl(String id, Instant updatedAt, String url) {
        return OutlineClientModels.document(
                id, url, id, T1, updatedAt, id, null, COLLECTION_ID, null, null, null, null);
    }

    private static OutlineDocumentModel archivedMeta(String id, Instant updatedAt, Instant archivedAt) {
        return OutlineClientModels.document(
                id, "/doc/" + id, id, T1, updatedAt, id, null, COLLECTION_ID, null, null, null, archivedAt);
    }

    /* A row of the mirror, with its own id, as the database gives one. */
    private OutlineDocument mirrored(String documentId) {
        OutlineDocument doc = new OutlineDocument();
        doc.setId(mirrorIds.incrementAndGet());
        doc.setWorkspaceId(WORKSPACE);
        doc.setConnectionId(CONNECTION);
        doc.setDocumentId(documentId);
        doc.setCollectionId(COLLECTION_ID);
        return doc;
    }

    /*
     * Puts docs in the mirror: the reconcile reads them as body-free snapshots, and a write
     * re-reads the row it is about to mutate — so both lookups must resolve to the same instances the
     * test then asserts on.
     */
    private void inMirror(OutlineDocument... docs) {
        List<OutlineDocumentSnapshot> snapshots =
                Arrays.stream(docs).map(OutlineDocumentSnapshot::of).toList();
        lenient()
                .when(documentRepository.findSnapshotsByWorkspaceIdAndConnectionId(WORKSPACE, CONNECTION))
                .thenReturn(snapshots);
        for (OutlineDocument doc : docs) {
            lenient()
                    .when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, doc.getDocumentId()))
                    .thenReturn(Optional.of(OutlineDocumentSnapshot.of(doc)));
            lenient()
                    .when(documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(
                            WORKSPACE, CONNECTION, doc.getDocumentId()))
                    .thenReturn(Optional.of(doc));
        }
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public String unlistedCopy() {
        return "doc-unlisted";
    }

    @Override
    public Set<String> removedCopies(Answer answer) {
        OutlineDocument listed = mirrored("doc-0");
        OutlineDocument unlisted = mirrored(unlistedCopy());
        inMirror(listed, unlisted);
        String document = """
            {"id":"doc-%d","title":"Design","collectionId":"col-1","publishedAt":"2026-01-01T00:00:00Z","updatedAt":"2026-02-01T00:00:00.000Z"}\
            """;
        String firstPage = IntStream.range(0, 100).mapToObj(document::formatted).collect(Collectors.joining(","));
        AtomicInteger pages = new AtomicInteger();
        // The client reads the list, because it is the client that recognizes a missing part.
        ExchangeFunction outline = request -> {
            if (pages.getAndIncrement() == 0) return answer(HttpStatus.OK, "{\"data\":[" + firstPage + "]}");
            return switch (answer) {
                case COMPLETE -> answer(HttpStatus.OK, "{\"data\":[]}");
                case INCOMPLETE -> answer(HttpStatus.OK, "{}");
                case SLOW -> Mono.error(new IllegalStateException("Timeout on blocking read"));
                case LIMITED -> answer(HttpStatus.TOO_MANY_REQUESTS, "{}");
            };
        };
        var client = OutlineClientFixture.client(outline, SERVER_URL);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenAnswer(call -> client.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB));
        lenient()
                .when(outlineApiClient.exportDocument(eq(SERVER_URL), eq("token"), anyString()))
                .thenReturn("# body");

        service(200).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        return Stream.of(listed, unlisted)
                .filter(OutlineDocument::isDeleted)
                .map(OutlineDocument::getDocumentId)
                .collect(Collectors.toSet());
    }

    private static Mono<ClientResponse> answer(HttpStatus status, String body) {
        return Mono.just(ClientResponse.create(status)
                .header("Content-Type", "application/json")
                .header("Retry-After", "600")
                .body(body)
                .build());
    }

    private void connected(ConnectionFencingToken token) {
        workspaces.connect(
                OutlineClientFixture.connection(OutlineClientFixture.access(WORKSPACE, "team-1", SERVER_URL, token)),
                "token");
    }

    private static ConnectionFencingToken generations(long lifecycle, long credential) {
        return new ConnectionFencingToken(CONNECTION, IntegrationKind.OUTLINE, lifecycle, credential);
    }

    @Test
    void shouldRejectAnotherRowForTheSameTeamBeforeReadingCredentials() {
        var sources = OutlineClientFixture.sources(access());
        assertThat(sources.access(WORKSPACE, 99L)).isEmpty();
        verifyNoInteractions(outlineApiClient, documentRepository, collectionRepository);
        assertThat(workspaces.tokenReads()).isZero();
        var grant = sources.access(WORKSPACE, CONNECTION).orElseThrow();
        service(10).syncWorkspace(grant, null, SyncJobType.RECONCILIATION, EventSteps.untracked());
        verify(outlineApiClient).listCollections(SERVER_URL, "token", LimitWaits.JOB);
    }

    @Test
    void shouldStopBeforeTheNextProviderReadWhenTheKeyChangesDuringEnumeration() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenAnswer(call -> {
                    connected(generations(3L, 8L));
                    return List.of(meta("doc-1", T2));
                });
        var sync = service(10);
        assertThatThrownBy(() -> sync.syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked()))
                .isInstanceOf(ConnectionEndedException.class);
        verify(outlineApiClient, never()).listCollectionDocuments(anyString(), anyString(), anyString());
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldRejectAnEarlierGrantBeforeReadingTheReplacementCredential() {
        var sync = service(10);
        connected(generations(3L, 8L));
        sync.refreshDocument(REF, "documents.delete", "doc-1", UNDATED, EventSteps.untracked());

        connected(generations(5L, 7L));
        sync.refreshCollectionCatalog(REF, EventSteps.untracked());

        workspaces.disconnect(WORKSPACE);
        sync.syncPendingCollections(REF, null);

        connected(ConnectionFencingToken.from(REF.grant()));
        workspaces.suspend(WORKSPACE);
        sync.syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verifyNoInteractions(outlineApiClient, documentRepository, collectionRepository);
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void budgetExhaustion_keepsCollectionPendingWithoutWatermarkOrTombstones() {
        // Two docs need an export but only one budget unit exists; a stale mirrored row would be
        // tombstone bait if the pass wrongly counted as clean.
        OutlineDocument staleRow = mirrored("doc-stale");
        inMirror(staleRow);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2), meta("doc-2", T1)));
        when(outlineApiClient.exportDocument(eq(SERVER_URL), eq("token"), anyString()))
                .thenReturn("# body");

        service(1).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
        assertThat(staleRow.isDeleted()).isFalse();
        // Coverage counters are written even on a budget-exhausted pass — the enumeration completed
        // (upstream = doc-1 + doc-2; the local-only stale row is not upstream).
        assertThat(collection.getDocumentsUpstream()).isEqualTo(2);
        assertThat(collection.getExportsSkippedForBudget()).isEqualTo(1);
        // Newest-first ordering means the single budget unit went to doc-1.
        verify(outlineApiClient).exportDocument(SERVER_URL, "token", "doc-1");
        verify(outlineApiClient, never()).exportDocument(SERVER_URL, "token", "doc-2");
    }

    /* The clock of this server is ahead of the database in the first two rows and behind it in the last one. */
    @ParameterizedTest
    @CsvSource({
        "2026-02-01T00:00:00Z,2026-02-01T00:01:00Z,false,2",
        "2026-02-01T00:00:00Z,2026-02-01T00:01:00Z,true,2",
        "2100-02-01T00:00:00Z,2100-01-31T23:59:00Z,false,1"
    })
    void shouldReadACollectionAgainInAJobThatStartedAfterItsLastPassByTheClockOfTheDatabase(
            Instant passStart, Instant jobStart, boolean waitingPass, int reads) {
        when(collectionRepository.databaseNow()).thenReturn(passStart);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        var sync = service(10);
        if (waitingPass) {
            sync.syncPendingCollections(REF, null);
        } else {
            sync.syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());
        }
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);

        SyncExecutionHandle job = mock(SyncExecutionHandle.class);
        when(job.startedAt()).thenReturn(jobStart);
        sync.syncWorkspace(REF, job, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, times(reads)).listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB);
    }

    @Test
    void cleanPass_marksCompleteAndTombstonesVanishedRows() {
        OutlineDocument staleRow = mirrored("doc-stale");
        staleRow.setBodyMarkdown("# old");
        staleRow.setCreatedBySubject("user-1");
        inMirror(staleRow);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# body");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collection.getDocumentsSyncedAt()).isNotNull();
        assertThat(collection.getDocumentsUpstream()).isEqualTo(1);
        assertThat(collection.getExportsSkippedForBudget()).isZero();
        assertThat(staleRow.isDeleted()).isTrue();
        assertThat(staleRow.getBodyMarkdown()).isNull();
        assertThat(staleRow.getCreatedBySubject()).isNull();
    }

    /*
     * #5774 A10: a tree-only node carries no authorship, so the sync reads documents.info first. The write needs
     * the people to admit them: the write fence takes a person under an erasure restriction off the document there.
     */
    @Test
    void treeOnlyNode_readsItsAuthorshipForTheWriteAndIsExported() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID))
                .thenReturn(List.of(OutlineClientModels.node("doc-tree", "Tree only", "/doc/doc-tree", List.of())));
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.of(OutlineClientModels.document(
                        "doc-tree",
                        "/doc/doc-tree",
                        "Tree only",
                        T1,
                        T2,
                        "doc-tree",
                        null,
                        COLLECTION_ID,
                        null,
                        null,
                        List.of("collaborator"),
                        null)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-tree")).thenReturn("# team words");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(documentRepository).saveAndFlush(argThat(d -> {
            var collaborators = d.getCollaboratorSubjects();
            return "doc-tree".equals(d.getDocumentId())
                    && T2.equals(d.getOutlineUpdatedAt())
                    && "# team words".equals(d.getBodyMarkdown())
                    && collaborators.contains("collaborator");
        }));
    }

    private void listTreeOnlyNode() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID))
                .thenReturn(List.of(OutlineClientModels.node("doc-tree", "Tree only", "/doc/doc-tree", List.of())));
    }

    @ParameterizedTest
    @CsvSource({"tree,false", "tree,true", "list,false", "archive,true"})
    void shouldSkipExportWhenOutlineReportsADraftOrDeletion(String source, boolean deleted) {
        reportDocument(
                source,
                OutlineClientModels.document(
                        "doc-tree", deleted ? COLLECTION_ID : null, deleted ? T1 : null, deleted ? T2 : null));

        reconcile();

        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
        verify(documentRepository, never()).saveAndFlush(any());
    }

    private void reportDocument(String source, OutlineDocumentModel document) {
        if (source.equals("tree")) {
            listTreeOnlyNode();
            when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                    .thenReturn(Optional.of(document));
        } else if (source.equals("list")) {
            when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                    .thenReturn(List.of(document));
        } else {
            when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                    .thenReturn(List.of(document));
        }
    }

    @Test
    void shouldClearThePreviousCopyWhenTheTreeStillShowsADraft() {
        var previous = mirrored("doc-tree");
        previous.setBodyMarkdown("previous body");
        previous.setOutlineUpdatedAt(T1);
        inMirror(previous);
        reportDocument("tree", OutlineClientModels.document("doc-tree", null, null, null));

        reconcile();

        assertThat(previous.isDeleted()).isTrue();
        assertThat(previous.getBodyMarkdown()).isNull();
        verify(erasure).deletedInOutline(WORKSPACE, previous.getId());
        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
    }

    @Test
    void shouldContinueAfterARefusedTreeDocumentAndClearItsDatedCopyAtTheEnd() {
        var previous = mirrored("doc-tree");
        previous.setBodyMarkdown("previous body");
        previous.setOutlineUpdatedAt(T1);
        inMirror(previous);
        when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID))
                .thenReturn(List.of(
                        OutlineClientModels.node("doc-tree", "Hidden", "/doc/doc-tree", List.of()),
                        OutlineClientModels.node("later", "Later", "/doc/later", List.of())));
        var client = OutlineClientFixture.client(
                request -> Mono.just(ClientResponse.create(HttpStatus.FORBIDDEN)
                        .header("Content-Type", "application/json")
                        .body("{\"error\":\"authorization_error\"}")
                        .build()),
                SERVER_URL);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-tree"))
                .thenAnswer(call -> client.getDocumentInfo(SERVER_URL, "token", "doc-tree"));
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenCallRealMethod();
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "later"))
                .thenReturn(Optional.of(meta("later", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "later")).thenReturn("later body");
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenAnswer(call -> {
                    assertThat(previous.isDeleted()).isFalse();
                    return List.of(archivedMeta("archive", T1, T2));
                });
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "archive")).thenReturn("archive body");

        reconcile();

        assertThat(collection.getLastSyncError()).isNull();
        verify(outlineApiClient).exportDocument(SERVER_URL, "token", "later");
        verify(outlineApiClient).exportDocument(SERVER_URL, "token", "archive");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
        assertThat(previous.isDeleted()).isTrue();
        verify(erasure).deletedInOutline(WORKSPACE, previous.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepAnUnreadableTreeNodeUntilACompleteReconciliation(boolean initial) {
        var previous = vanished("doc-tree");
        listTreeOnlyNode();
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.empty());
        if (!initial) {
            when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                    .thenThrow(new OutlineApiException("Archive unavailable"));
        }

        service(10)
                .syncWorkspace(
                        REF, null, initial ? SyncJobType.INITIAL : SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(previous.getBodyMarkdown()).isEqualTo("# body");
        verifyNoInteractions(erasure);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void shouldKeepAnUnreadableTreeNodeListedByAnotherCollection(boolean treeFirst, boolean exportFails) {
        var source = registerSecondCollection();
        if (treeFirst) {
            when(collectionRepository.findForSync(WORKSPACE, CONNECTION, MirrorState.ENABLED))
                    .thenReturn(List.of(source, collection));
        }
        var previous = mirrored("doc-tree");
        previous.setBodyMarkdown("moved");
        previous.setCollectionId(COLLECTION_ID_B);
        inMirror(previous);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-tree", T2)));
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());
        var export = when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-tree"));
        if (exportFails) export.thenThrow(new OutlineApiException("Export failed"));
        else export.thenReturn("new body");
        when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID_B))
                .thenReturn(List.of(OutlineClientModels.node("doc-tree", "Moved", "/doc/doc-tree", List.of())));
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.empty());

        reconcile();

        assertThat(previous.getBodyMarkdown()).isEqualTo(exportFails ? "moved" : "new body");
        verifyNoInteractions(erasure);
        assertThat(source.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheMoveWhenTheDestinationListsItButItsTreeFails(boolean inTree) {
        var destination = registerSecondCollection();
        var previous = vanished("doc-tree");
        if (inTree) {
            listTreeOnlyNode();
        } else {
            // The source sweeps a vanished row immediately. Only the earlier listing can protect it.
            when(collectionRepository.findForSync(WORKSPACE, CONNECTION, MirrorState.ENABLED))
                    .thenReturn(List.of(destination, collection));
        }
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of(OutlineClientModels.document("doc-tree", COLLECTION_ID_B, T2, null)));
        when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID_B))
                .thenThrow(new OutlineApiException("Tree unavailable"));

        reconcile();

        assertThat(destination.getLastSyncError()).isNotNull();
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(previous.getBodyMarkdown()).isEqualTo("# body");
        if (!inTree) verify(outlineApiClient, never()).findReadableDocument(SERVER_URL, "token", "doc-tree");
        verifyNoInteractions(erasure);
    }

    @Test
    void shouldKeepTheMoveWhenAWaitingPassSkipsTheDestinationAfterCancellation() {
        var destination = registerSecondCollection();
        destination.setSyncStatus(SyncStatus.COMPLETE);
        var previous = vanished("doc-tree");
        listTreeOnlyNode();
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of(OutlineClientModels.document("doc-tree", COLLECTION_ID_B, T2, null)));
        var cancelled = new AtomicBoolean();
        var job = mock(SyncExecutionHandle.class);
        when(job.isCancellationRequested()).thenAnswer(call -> cancelled.get());
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-tree")).thenAnswer(call -> {
            cancelled.set(true);
            throw new OutlineApiException("Export failed");
        });
        var sync = service(10);
        sync.syncWorkspace(REF, job, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(destination.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        sync.syncPendingCollections(REF, null);

        verify(outlineApiClient).listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB);
        assertThat(previous.getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verifyNoInteractions(erasure);
    }

    @Test
    void shouldKeepTheCopyWhenTheJobAlreadyReadTheOtherCollection() {
        var other = registerSecondCollection();
        other.setDocumentsSyncedAt(T2);
        other.setSyncStatus(SyncStatus.COMPLETE);
        var previous = vanished("doc-tree");
        listTreeOnlyNode();
        var job = mock(SyncExecutionHandle.class);
        when(job.startedAt()).thenReturn(T1);

        service(10).syncWorkspace(REF, job, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, never()).listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB);
        assertThat(previous.getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verifyNoInteractions(erasure);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancel", "limit", "outage", "grant"})
    void shouldLeaveTheCollectionPendingWhenTreeConfirmationStops(String reason) {
        var previous = vanished("doc-tree");
        collection.setSyncStatus(SyncStatus.COMPLETE);
        listTreeOnlyNode();
        var handle = mock(SyncExecutionHandle.class);
        when(handle.isCancellationRequested())
                .thenAnswer(call -> reason.equals("cancel") && collection.getSyncStatus() == SyncStatus.PENDING);
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.empty())
                .thenAnswer(call -> {
                    if (reason.equals("limit"))
                        throw new ThrottleException(Instant.now().plusSeconds(600));
                    if (reason.equals("outage")) throw new OutlineApiException("Unavailable");
                    workspaces.disconnect(WORKSPACE);
                    when(locks.share(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                            .thenReturn(false);
                    return Optional.empty();
                });

        service(10).syncWorkspace(REF, handle, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(previous.getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
        verifyNoInteractions(erasure);
    }

    @Test
    void shouldRetryTreeConfirmationInAPendingSyncAndCompleteOnlyOnce() {
        var previous = vanished("doc-tree");
        listTreeOnlyNode();
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.empty());
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, previous.getId()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, previous.getId()))
                .thenAnswer(call -> call.getArgument(0));
        var handle = mock(SyncExecutionHandle.class);

        service(10).syncPendingCollections(REF, handle);

        verify(documentRepository, times(3)).saveAndFlush(previous);
        verify(outlineApiClient).listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB);
        verify(handle).progress(eq(1), eq(1), any());
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(previous.isDeleted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCheckTheTimeOfADraftButNotOfAMoveWhenTheSweepReadsTheNodeAgain(boolean moved) {
        var previous = mirrored("doc-tree");
        previous.setBodyMarkdown("newer publication");
        previous.setOutlineUpdatedAt(T2);
        inMirror(previous);
        listTreeOnlyNode();
        var current = mock(OutlineDocumentModel.class);
        when(current.getId()).thenReturn("doc-tree");
        when(current.getUpdatedAt()).thenReturn(T1);
        if (moved) {
            when(current.getPublishedAt()).thenReturn(T1);
            when(current.getCollectionId()).thenReturn("not-mirrored");
        }
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(current));

        reconcile();

        verify(outlineApiClient, times(2)).findReadableDocument(SERVER_URL, "token", "doc-tree");
        assertThat(previous.isDeleted()).isEqualTo(moved);
        if (!moved) {
            assertThat(previous.getBodyMarkdown()).isEqualTo("newer publication");
            verifyNoInteractions(erasure);
        }
    }

    @Test
    void shouldKeepANewerPublicationWhenTheDeletionHasOnlyADeletionTime() {
        var previous = mirrored("doc-tree");
        previous.setBodyMarkdown("published again");
        previous.setOutlineUpdatedAt(T2);
        inMirror(previous);
        reportDocument("list", OutlineClientModels.document("doc-tree", COLLECTION_ID, T1, T1));

        reconcile();

        assertThat(previous.getBodyMarkdown()).isEqualTo("published again");
        verifyNoInteractions(erasure);
        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
    }

    @ParameterizedTest
    @CsvSource({"list,false", "list,true", "archive,false", "archive,true"})
    void shouldConfirmAnUndatedListingBeforeClearingADatedCopy(String source, boolean confirmed) {
        var previous = mirrored("doc-tree");
        previous.setBodyMarkdown("published body");
        previous.setOutlineUpdatedAt(T2);
        inMirror(previous);
        var draft = OutlineClientModels.document("doc-tree", null, null, null);
        reportDocument(source, draft);
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(confirmed ? Optional.of(draft) : Optional.empty());

        reconcile();

        verify(outlineApiClient).findReadableDocument(SERVER_URL, "token", "doc-tree");
        assertThat(previous.isDeleted()).isEqualTo(confirmed);
        if (!confirmed) verifyNoInteractions(erasure);
        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheCopyPublishedWhileTheTreeNodeWasRead(boolean hidden) {
        var previous = vanished("doc-tree");
        listTreeOnlyNode();
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenAnswer(call -> {
                    previous.setVersion(2L);
                    previous.setOutlineUpdatedAt(T2);
                    previous.setBodyMarkdown("published again");
                    return hidden
                            ? Optional.empty()
                            : Optional.of(OutlineClientModels.document("doc-tree", null, null, null));
                });

        reconcile();

        assertThat(previous.getBodyMarkdown()).isEqualTo("published again");
        verifyNoInteractions(erasure);
        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
    }

    @Test
    void shouldKeepThePreviousCopyWhenTheTreeReadCannotBeConfirmed() {
        var previous = vanished("doc-tree");
        listTreeOnlyNode();
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenThrow(new OutlineApiException("Outline is down"));

        reconcile();

        assertThat(previous.getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getLastSyncError()).isNotNull();
        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
        verify(documentRepository, never()).saveAndFlush(any());
    }

    /* A tree-only node whose authorship cannot be read is skipped in this pass: no body without its people. */
    @Test
    void treeOnlyNode_withoutReadableAuthorship_isNotWritten() {
        listTreeOnlyNode();
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-tree"))
                .thenReturn(Optional.empty());

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, never()).exportDocument(any(), any(), eq("doc-tree"));
        verify(documentRepository, never()).saveAndFlush(argThat(d -> "doc-tree".equals(d.getDocumentId())));
    }

    /* An archived document without a body is exported once, and its listed people reach the write that admits them. */
    @Test
    void archivedDocument_withoutABody_isExportedWithItsPeople() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(OutlineClientModels.document(
                        "doc-archived",
                        "/doc/doc-archived",
                        "Archived",
                        T1,
                        T2,
                        "doc-archived",
                        null,
                        COLLECTION_ID,
                        null,
                        null,
                        List.of("collaborator"),
                        T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-archived"))
                .thenReturn("# archived words");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(documentRepository).saveAndFlush(argThat(d -> {
            var collaborators = d.getCollaboratorSubjects();
            return "doc-archived".equals(d.getDocumentId())
                    && "# archived words".equals(d.getBodyMarkdown())
                    && collaborators.contains("collaborator");
        }));
    }

    // Upstream deletion is inferred only on RECONCILIATION, in every integration (ADR 0024).

    @Test
    void initialPass_tombstonesNothing_evenWhenACleanEnumerationOmitsAMirroredDocument() {
        // Identical fixture to cleanPass_marksCompleteAndTombstonesVanishedRows: the enumeration is clean
        // and doc-stale is absent upstream. An INITIAL job must still not infer a deletion — the mirror is
        // being populated, so "absent from the mirror's own half-built state" is not evidence of anything.
        // This is the rule every SCM sweep already obeys.
        OutlineDocument staleRow = mirrored("doc-stale");
        staleRow.setBodyMarkdown("# old");
        staleRow.setCreatedBySubject("user-1");
        inMirror(staleRow);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# body");

        service(10).syncWorkspace(REF, null, SyncJobType.INITIAL, EventSteps.untracked());

        // Everything else about the pass is unchanged: it still upserts and still completes cleanly.
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collection.getDocumentsSyncedAt()).isNotNull();
        assertThat(collection.getDocumentsUpstream()).isEqualTo(1);
        assertThat(collection.getExportsSkippedForBudget()).isZero();
        // Only the tombstone is withheld — body, authorship and the marker itself survive untouched.
        assertThat(staleRow.isDeleted()).isFalse();
        assertThat(staleRow.getBodyMarkdown()).isEqualTo("# old");
        assertThat(staleRow.getCreatedBySubject()).isEqualTo("user-1");
    }

    @Test
    void reconciliationPass_withTheSameFixture_doesTombstoneTheVanishedDocument() {
        // Same fixture as the INITIAL test but RECONCILIATION: the tombstone lands, proving the gate
        // discriminates on job type alone.
        OutlineDocument staleRow = mirrored("doc-stale");
        staleRow.setBodyMarkdown("# old");
        staleRow.setCreatedBySubject("user-1");
        inMirror(staleRow);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# body");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(staleRow.isDeleted()).isTrue();
        assertThat(staleRow.getBodyMarkdown()).isNull();
        assertThat(staleRow.getCreatedBySubject()).isNull();
    }

    @Test
    void reconciliationPass_withAnIncompleteEnumeration_stillTombstonesNothing() {
        // The two guards are independent and both must hold. Here the job type permits a sweep, but the
        // enumeration ran out of export budget, so it is not provably clean — fail closed, delete nothing.
        OutlineDocument staleRow = mirrored("doc-stale");
        staleRow.setBodyMarkdown("# old");
        inMirror(staleRow);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2), meta("doc-2", T1)));
        when(outlineApiClient.exportDocument(eq(SERVER_URL), eq("token"), anyString()))
                .thenReturn("# body");

        service(1).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(staleRow.isDeleted()).isFalse();
        assertThat(staleRow.getBodyMarkdown()).isEqualTo("# old");
    }

    @Test
    void cleanPass_unchangedDocumentWithMatchingMetadata_touchesNoDocumentRowAtAll() {
        // Steady state: a stable wiki must not re-read or re-write a document whose body is current AND whose
        // denormalized metadata already matches. The reconcile decides this off the body-free snapshot alone —
        // no full-entity load (findByWorkspaceIdAndConnectionIdAndDocumentId) and no saveAndFlush.
        OutlineDocument settled = mirrored("doc-1");
        settled.setContentHash("hash-1");
        settled.setOutlineUpdatedAt(T1);
        settled.setBodyMarkdown("# body");
        settled.setTitle("doc-1"); // meta("doc-1", ...) carries title == id
        settled.setSlug("doc-1"); // no url on meta → slug falls back to urlId == id
        settled.setCollectionSlug("col1"); // catalog refresh sets the collection urlId to "col1"
        inMirror(settled);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T1)));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        // Not exported, not loaded as an entity, not written — the whole per-document write transaction is skipped.
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        verify(documentRepository, never())
                .findByWorkspaceIdAndConnectionIdAndDocumentId(anyLong(), anyLong(), eq("doc-1"));
        verify(documentRepository, never()).saveAndFlush(any());
        // The pass still completes cleanly and does not tombstone the settled row.
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(settled.isDeleted()).isFalse();
    }

    @Test
    void cleanPass_unchangedBodyButRenamedTitle_rewritesMetadataWithoutReExporting() {
        // Body current (hash + updatedAt match) but the title drifted upstream: the row must be rewritten to
        // pick up the new metadata, yet never re-exported — the export budget is for changed bodies only.
        OutlineDocument renamed = mirrored("doc-1");
        renamed.setContentHash("hash-1");
        renamed.setOutlineUpdatedAt(T1);
        renamed.setBodyMarkdown("# body");
        renamed.setTitle("stale title");
        renamed.setSlug("doc-1");
        renamed.setCollectionSlug("col1");
        inMirror(renamed);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T1)));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        assertThat(renamed.getTitle()).isEqualTo("doc-1");
        assertThat(renamed.getBodyMarkdown()).isEqualTo("# body");
        verify(documentRepository).saveAndFlush(argThat(d -> "doc-1".equals(d.getDocumentId())));
    }

    // A pass that dies mid-way must never take the mirror with it.

    @Test
    void rateLimitMidPass_keepsEveryMirroredDocument_noTombstoneNoBodyLoss() {
        // The 429 arrives on doc-1's export, AFTER the enumeration returned a list that no longer
        // contains doc-2. If the pass were treated as clean, doc-2 would be tombstoned — its body, hash
        // and authorship irreversibly dropped — because a document Outline throttled us out of listing is
        // indistinguishable from one that was deleted. It must not be.
        OutlineDocument docOne = mirrored("doc-1");
        docOne.setBodyMarkdown("# one");
        docOne.setContentHash("hash-1");
        docOne.setOutlineUpdatedAt(T1);
        OutlineDocument docTwo = mirrored("doc-2");
        docTwo.setBodyMarkdown("# two");
        docTwo.setContentHash("hash-2");
        docTwo.setOutlineUpdatedAt(T1);
        docTwo.setCreatedBySubject("user-2");
        inMirror(docOne, docTwo);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(
                        List.of(meta("doc-1", T2)) // doc-1 changed upstream; doc-2 is simply absent from this listing
                        );
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1"))
                .thenThrow(new ThrottleException(Instant.now().plusSeconds(600)));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
        assertThat(docTwo.isDeleted()).isFalse();
        assertThat(docTwo.getBodyMarkdown()).isEqualTo("# two");
        assertThat(docTwo.getContentHash()).isEqualTo("hash-2");
        assertThat(docTwo.getCreatedBySubject()).isEqualTo("user-2");
        assertThat(docOne.isDeleted()).isFalse();
        assertThat(docOne.getBodyMarkdown()).isEqualTo("# one");
        verify(documentRepository, never()).saveAndFlush(argThat(OutlineDocument::isDeleted));
    }

    @Test
    void tokenRevokedMidSync_keepsEveryMirroredDocument_andRecordsTheError() {
        // A 401 surfaces as a permanent OutlineApiException. The collection records it and is skipped;
        // "the token can no longer see these documents" is emphatically not "these documents are gone".
        OutlineDocument docOne = mirrored("doc-1");
        docOne.setBodyMarkdown("# one");
        docOne.setContentHash("hash-1");
        docOne.setCreatedBySubject("user-1");
        inMirror(docOne);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenThrow(new OutlineApiException("Outline /api/documents.list failed (HTTP 401)"));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getLastSyncError()).contains("401");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
        assertThat(docOne.isDeleted()).isFalse();
        assertThat(docOne.getBodyMarkdown()).isEqualTo("# one");
        assertThat(docOne.getContentHash()).isEqualTo("hash-1");
        assertThat(docOne.getCreatedBySubject()).isEqualTo("user-1");
        verify(documentRepository, never()).saveAndFlush(argThat(OutlineDocument::isDeleted));
    }

    @Test
    void rateLimit_abortsThePassWithoutMarkingComplete() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenThrow(new ThrottleException(Instant.now().plusSeconds(600)));
        SyncExecutionHandle handle = mock(SyncExecutionHandle.class);

        service(10).syncWorkspace(REF, handle, SyncJobType.RECONCILIATION, EventSteps.untracked());

        ArgumentCaptor<SyncProgress> warning = ArgumentCaptor.forClass(SyncProgress.class);
        verify(handle).reportWarnings(warning.capture());
        assertThat(warning.getValue().currentStep())
                .isEqualTo("Collection synchronization stopped at the provider rate limit.");

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
    }

    @Test
    void syncOneCollection_apiFailureMessageOverColumnWidth_truncatesLastSyncErrorAtTheBoundary() {
        // outline.collection.last_sync_error is 2048 chars wide; an oversized exception message must be
        // clamped, not rejected or silently widened.
        String overLongMessage = "x".repeat(2100);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenThrow(new OutlineApiException(overLongMessage));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getLastSyncError()).hasSize(2048);
        assertThat(collection.getLastSyncError()).isEqualTo(overLongMessage.substring(0, 2048));
    }

    @Test
    void shouldConfirmAnUndatedDeleteBeforeTombstoning() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        inMirror(row);

        service(10).refreshDocument(REF, "documents.delete", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getBodyMarkdown()).isNull();
        verify(outlineApiClient).getDocumentInfo(SERVER_URL, "token", "doc-1");
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
    }

    @Test
    void shouldKeepAnUndatedSoftDeleteTombstonedWhenTheProviderStillReturnsIt() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);
        OutlineDocumentModel deleted = mock(OutlineDocumentModel.class);
        when(deleted.getDeletedAt()).thenReturn(T2);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(deleted));

        service(10).refreshDocument(REF, "documents.delete", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getBodyMarkdown()).isNull();
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
    }

    // Archive is not delete: soft, recoverable, content kept.

    @Test
    void refreshDocument_archiveEvent_keepsContentAndStampsArchivedAt_noApiCall() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setContentHash("hash");
        row.setCreatedBySubject("user-1");
        inMirror(row);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1"))
                .thenReturn(Optional.of(archivedMeta("doc-1", T2, T2)));

        service(10).refreshDocument(REF, "documents.archive", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.isDeleted()).isFalse();
        assertThat(row.getArchivedAt()).isNotNull();
        // Unlike a tombstone, archiving keeps the body, hash, and authors.
        assertThat(row.getBodyMarkdown()).isEqualTo("# body");
        assertThat(row.getContentHash()).isEqualTo("hash");
        assertThat(row.getCreatedBySubject()).isEqualTo("user-1");
        verify(outlineApiClient).getDocumentInfo(SERVER_URL, "token", "doc-1");
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
    }

    @Test
    void refreshDocument_archiveEvent_noMirroredRow_isNoOp() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());

        service(10).refreshDocument(REF, "documents.archive", "doc-1", UNDATED, EventSteps.untracked());

        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void refreshDocument_unarchiveEvent_refreshesLiveAndClearsArchivedAt() {
        OutlineDocument row = mirrored("doc-1");
        row.setArchivedAt(Instant.parse("2026-01-15T00:00:00Z"));
        row.setBodyMarkdown("# stale");
        row.setContentHash("stale-hash");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");

        service(10).refreshDocument(REF, "documents.unarchive", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.getArchivedAt()).isNull();
        assertThat(row.getBodyMarkdown()).isEqualTo("# fresh");
    }

    @ParameterizedTest
    @ValueSource(longs = {2, 3})
    void shouldOnlyRefreshReadersForTheExactRevisionBeforeRecordingAnUpdate(long upstreamRevision) {
        var row = mirrored("doc-1");
        row.setOutlineUpdatedAt(T2);
        row.setBodyMarkdown("content");
        row.setContentHash("hash");
        row.setOutlineRevision(2L);
        row.setVersion(5L);
        row.setPublishedAt(T1);
        inMirror(row);
        collection.recordAccess(collection.selection(), T1, "read");
        var sync = service(10);
        var document = new OutlineContent.Document(
                "doc-1",
                COLLECTION_ID,
                null,
                "title",
                null,
                null,
                T1,
                T2,
                T1,
                null,
                null,
                null,
                null,
                List.of(),
                BigDecimal.valueOf(upstreamRevision),
                "content");
        Mockito.doReturn(document)
                .when(content)
                .text(REF, OutlineContent.Part.DOCUMENT, "doc-1", OutlineContent.Mode.DELIVERY);
        var steps = TestEventAttempt.receivedAt(T2);
        sync.refreshDocument(REF, "documents.update", "doc-1", noticed(T2), steps);

        var order = inOrder(content, memberships);
        if (upstreamRevision == 2) {
            order.verify(content).listDocumentUsers(REF, "doc-1", null, OutlineContent.Mode.DELIVERY);
            order.verify(memberships)
                    .store(
                            eq(REF),
                            eq(collection.selection()),
                            eq(T2),
                            any(),
                            argThat(users -> users.keySet().equals(Set.of(OutlineDocumentSnapshot.of(row)))));
        } else {
            verifyNoInteractions(memberships);
        }
    }

    @Test
    void shouldReadTheDocumentFromOutlineBecauseANoticeHasNoTitleAndNoAuthor() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");

        service(10).refreshDocument(REF, "documents.update", "doc-1", noticed(T2), EventSteps.untracked());

        verify(documentRepository)
                .saveAndFlush(argThat(d -> "doc-1".equals(d.getTitle()) && "# fresh".equals(d.getBodyMarkdown())));
    }

    @Test
    void shouldAskOutlineNothingAboutANewDraftInNoCollection() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-x"))
                .thenReturn(Optional.empty());

        service(10)
                .refreshDocument(
                        REF,
                        "documents.update",
                        "doc-x",
                        new OutlineDocumentNotice(null, T2, null),
                        EventSteps.untracked());

        verifyNoInteractions(outlineApiClient);
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldAskOutlineNothingAboutADocumentOfACollectionThatNobodyChose() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-x"))
                .thenReturn(Optional.empty());
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WORKSPACE, CONNECTION, "other-col"))
                .thenReturn(Optional.empty());

        service(10)
                .refreshDocument(
                        REF,
                        "documents.update",
                        "doc-x",
                        new OutlineDocumentNotice("other-col", T2, null),
                        EventSteps.untracked());

        verifyNoInteractions(outlineApiClient);
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldNotBringBackADocumentThatWasDeletedAfterItsUpdate() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);
        OutlineDocumentModel deleted = mock(OutlineDocumentModel.class);
        when(deleted.getDeletedAt()).thenReturn(T2);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(deleted));

        service(10).refreshDocument(REF, "documents.update", "doc-1", noticed(T2), EventSteps.untracked());

        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getBodyMarkdown()).isNull();
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
    }

    @Test
    void shouldStoreNothingWhenTheDocumentIsNotPublished() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1"))
                .thenReturn(Optional.of(OutlineClientModels.document("doc-1", COLLECTION_ID, null, null)));

        service(10).refreshDocument(REF, "documents.update", "doc-1", noticed(T2), EventSteps.untracked());

        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void shouldClearAnUnpublishedDocumentThatOutlineRefuses() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-1"))
                .thenReturn(Optional.empty());

        service(10).refreshDocument(REF, "documents.unpublish", "doc-1", noticed(T2), EventSteps.untracked());

        verify(outlineApiClient, never()).getDocumentInfo(anyString(), anyString(), anyString());
        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getBodyMarkdown()).isNull();
    }

    /* The refusal alone proves no deletion. */
    @ParameterizedTest
    @ValueSource(strings = {"documents.update", "documents.archive", "documents.delete"})
    void shouldKeepADocumentThatOutlineRefusesForAnyOtherEvent(String event) {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);
        var refused = new OutlineApiException("403");
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenThrow(refused);

        assertThatThrownBy(() -> service(10).refreshDocument(REF, event, "doc-1", UNDATED, EventSteps.untracked()))
                .isExactlyInstanceOf(MirrorRead.Failure.class)
                .hasMessage(refused.getMessage());

        assertThat(row.isDeleted()).isFalse();
        assertThat(row.getBodyMarkdown()).isEqualTo("# body");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNotStoreADocumentThatWasClearedDuringTheSync(boolean archived) {
        OutlineDocument row = mirrored("doc-1");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(archived ? List.of() : List.of(meta("doc-1", T2)));
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(archived ? List.of(archivedMeta("doc-1", T2, T2)) : List.of());
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenAnswer(call -> {
            row.setDeletedAt(T2);
            return "# body";
        });

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient).exportDocument(SERVER_URL, "token", "doc-1");
        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getBodyMarkdown()).isNull();
    }

    /* The event says "unpublish", and Outline says that the document is published. */
    @Test
    void shouldKeepAPublishedDocumentWhenAnUnpublishEventArrives() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setContentHash("hash");
        row.setOutlineUpdatedAt(T2);
        inMirror(row);
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-1"))
                .thenReturn(Optional.of(meta("doc-1", T2)));

        service(10).refreshDocument(REF, "documents.unpublish", "doc-1", noticed(T2), EventSteps.untracked());

        verify(outlineApiClient).findReadableDocument(SERVER_URL, "token", "doc-1");
        assertThat(row.isDeleted()).isFalse();
        assertThat(row.getBodyMarkdown()).isEqualTo("# body");
    }

    @Test
    void shouldKeepStoredDocumentWhenReplayHasTheSameVersion() {
        OutlineDocument row = mirrored("doc-1");
        row.setTitle("Stored title");
        row.setBodyMarkdown("# stored body");
        row.setContentHash("stored-hash");
        row.setOutlineUpdatedAt(T2);
        inMirror(row);

        service(10).refreshDocument(REF, "documents.update", "doc-1", noticed(T2), EventSteps.untracked());

        assertThat(row.getTitle()).isEqualTo("Stored title");
        assertThat(row.getBodyMarkdown()).isEqualTo("# stored body");
        assertThat(row.isDeleted()).isFalse();
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void refreshDocument_olderNotice_leavesTheNewerMirrorAsItIs() {
        OutlineDocument row = mirrored("doc-1");
        row.setTitle("Renamed later");
        row.setBodyMarkdown("# later");
        row.setContentHash("later-hash");
        row.setOutlineUpdatedAt(T2);
        inMirror(row);

        service(10).refreshDocument(REF, "documents.update", "doc-1", noticed(T1), EventSteps.untracked());
        applyDeletion(Resource.DOCUMENT, "doc-1", T1);

        assertThat(row.getTitle()).isEqualTo("Renamed later");
        assertThat(row.getOutlineUpdatedAt()).isEqualTo(T2);
        assertThat(row.isDeleted()).isFalse();
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void syncWorkspace_archivedDocument_isSeenNotTombstoned_andNotReExportedWhenBodyPresent() {
        OutlineDocument existingArchived = mirrored("doc-archived");
        existingArchived.setItemId(71L);
        existingArchived.setBodyMarkdown("# already have it");
        existingArchived.setContentHash("hash");
        inMirror(existingArchived);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(archivedMeta("doc-archived", T1, T2)));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(existingArchived.isDeleted()).isFalse();
        assertThat(existingArchived.getArchivedAt()).isEqualTo(T2);
        verify(events)
                .publishEvent(new ProviderOccasion(
                        new ItemRef(WORKSPACE, 71L, DocumentEvents.DOCUMENT, CONNECTION),
                        EventType.ARCHIVED,
                        null,
                        T2,
                        FoundBy.SYNC,
                        null,
                        null,
                        new ProviderTime(T2)));
        assertThat(existingArchived.getBodyMarkdown()).isEqualTo("# already have it");
        // A body is already present — never re-export just because it is archived.
        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), eq("doc-archived"));
        // The clean pass still completes: the archived doc counted into the seen set.
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collection.getDocumentsUpstream()).isEqualTo(1);
    }

    @Test
    void syncWorkspace_archivedDocumentWithNoBody_exportsOnceToBackfillIt() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(archivedMeta("doc-archived", T1, T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-archived"))
                .thenReturn("# backfilled");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient).exportDocument(SERVER_URL, "token", "doc-archived");
        verify(documentRepository)
                .saveAndFlush(argThat(
                        d -> "doc-archived".equals(d.getDocumentId()) && "# backfilled".equals(d.getBodyMarkdown())));
    }

    @Test
    void syncWorkspace_archivedOnlyPass_stillCompletesCleanly() {
        // Only the archived doc is seen (no live docs); the pass is still clean — archived documents are
        // counted into the seen set, so completion is not blocked by their separate enumeration.
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(archivedMeta("doc-archived", T1, T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-archived"))
                .thenReturn("# backfilled");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collection.getDocumentsSyncedAt()).isNotNull();
        assertThat(collection.getDocumentsUpstream()).isEqualTo(1);
    }

    @Test
    void shouldWithdrawTheOldCopyWhenAMoveHasTheSameTimestamp() {
        var old = mirrored("moved");
        old.setOutlineUpdatedAt(T1);
        old.setBodyMarkdown("selected only");
        old.setContentHash("old");
        inMirror(old);
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "moved"))
                .thenReturn(Optional.of(OutlineClientModels.document("moved", "outside", T1, null)));

        service(10)
                .refreshDocument(
                        REF,
                        "documents.move",
                        "moved",
                        new OutlineDocumentNotice("outside", T1, null),
                        EventSteps.untracked());

        assertThat(old.isDeleted()).isTrue();
        assertThat(old.getBodyMarkdown()).isNull();
        verify(erasure).deletedInOutline(WORKSPACE, old.getId());
    }

    @Test
    void refreshDocument_updateOutsideMirroredCollections_isIgnored() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-x"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-x"))
                .thenReturn(Optional.of(OutlineClientModels.document(
                        "doc-x", null, "X", T1, T1, "doc-x", null, "other-col", null, null, null, null)));
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WORKSPACE, CONNECTION, "other-col"))
                .thenReturn(Optional.empty());

        service(10).refreshDocument(REF, "documents.update", "doc-x", UNDATED, EventSteps.untracked());

        verify(outlineApiClient, never()).exportDocument(anyString(), anyString(), anyString());
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void refreshDocument_updateInMirroredCollection_exportsAndUpserts() {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        verify(documentRepository)
                .saveAndFlush(argThat(d -> "doc-1".equals(d.getDocumentId()) && "# fresh".equals(d.getBodyMarkdown())));
    }

    @Test
    void shouldKeepStoredTextWhenAnExportHasNoData() {
        var saved = mirrored("doc-1");
        saved.setBodyMarkdown("keep this body");
        saved.setOutlineUpdatedAt(T1);
        inMirror(saved);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2)));
        var client = OutlineClientFixture.client(request -> answer(HttpStatus.OK, "{}"), SERVER_URL);
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1"))
                .thenAnswer(call -> client.exportDocument(SERVER_URL, "token", "doc-1"));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(saved.getBodyMarkdown()).isEqualTo("keep this body");
        assertThat(saved.getOutlineUpdatedAt()).isEqualTo(T1);
        assertThat(collection.getLastSyncError()).contains("no document text");
    }

    /* The job waits for a short limit. Move the provider clock forward before its second request. */
    @ParameterizedTest
    @ValueSource(ints = {403, 429})
    void shouldWaitForAShortLimitAndFinishTheCollection(int status) {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2)));
        var clock = new MutableClock(T1, ZoneOffset.UTC);
        var calls = new AtomicInteger();
        var client = OutlineClientFixture.client(
                request ->
                        calls.getAndIncrement() == 0 ? limited(status) : answer(HttpStatus.OK, "{\"data\":\"# body\"}"),
                clock,
                SERVER_URL);
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenAnswer(call -> {
            clock.advance(Duration.ofSeconds(30));
            return client.exportDocument(SERVER_URL, "token", "doc-1");
        });

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(calls).hasValue(2);
    }

    private static Mono<ClientResponse> limited(int status) {
        return Mono.just(ClientResponse.create(HttpStatus.valueOf(status))
                .header("Retry-After", "30")
                .build());
    }

    /* The exception returned to the inbox carries the time from the provider. */
    @ParameterizedTest
    @ValueSource(ints = {403, 429})
    void shouldGiveALimitedDeliveryBackToTheInbox(int status) {
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        var now = Instant.now();
        var client = OutlineClientFixture.client(
                request -> limited(status), new MutableClock(now, ZoneOffset.UTC), SERVER_URL);
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1"))
                .thenAnswer(call -> client.exportDocument(SERVER_URL, "token", "doc-1"));

        assertThatThrownBy(() ->
                        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked()))
                .isInstanceOfSatisfying(
                        ThrottleException.class,
                        limit -> assertThat(limit.until()).isEqualTo(now.plusSeconds(30)));

        verify(outlineApiClient).exportDocument(SERVER_URL, "token", "doc-1");
    }

    @Test
    void losingMembershipInvalidatesTheListingBeforeARateLimit() {
        collection.recordAccess(collection.selection(), T1, "read");
        var previous = collection.selection();
        var limited = new ThrottleException(Instant.now().plusSeconds(60));
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.DELIVERY))
                .thenThrow(limited);

        assertThatThrownBy(() -> service(10).refreshAccess(REF, EventSteps.untracked()))
                .isSameAs(limited);

        assertThat(collection.getReadersSyncedAt()).isNull();
        assertThat(collection.selection().generation()).isGreaterThan(previous.generation());
        assertThat(collection.confirmAccess(previous, 1, 1)).isFalse();
    }

    /* A delivery that names no document reads the whole workspace. It holds a worker of the inbox, so it never sleeps. */
    @Test
    void shouldGiveALimitedDeliveryBackToTheInboxWhenItNamesNoDocument() {
        var limited = new ThrottleException(Instant.now().plusMillis(50));
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.DELIVERY))
                .thenThrow(limited)
                .thenReturn(List.of());

        assertThatThrownBy(() -> service(10).syncWorkspace(REF, EventSteps.untracked()))
                .isSameAs(limited);

        verify(outlineApiClient).listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.DELIVERY);
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getLastSyncError()).isNull();
    }

    @Test
    void shouldNotTransferAListingToAnEditedDocumentBeforeItIsListedAgain() {
        var row = mirrored("doc-1");
        row.setOutlineUpdatedAt(T1);
        row.setReaderRegistration(7L);
        row.setReaderGeneration(3L);
        inMirror(row);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("Edited");

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.getBodyMarkdown()).isEqualTo("Edited");
        assertThat(row.getReaderRegistration()).isNull();
        assertThat(row.getReaderGeneration()).isNull();
    }

    @Test
    void refreshDocument_storesTheFullUrlSlug_matchingTheFullReconcilePath() {
        // The webhook targeted-refresh path must store the same slug format as full reconcile — the
        // full "<title-slug>-<urlId>" trailing URL segment, not the bare urlId — or a document linked
        // from a PR/issue right after creation won't resolve until the next full sync.
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1"))
                .thenReturn(Optional.of(metaWithUrl("doc-1", T2, "/doc/setup-guide-psUl8qCles")));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        verify(documentRepository).saveAndFlush(argThat(d -> "setup-guide-psUl8qCles".equals(d.getSlug())));
    }

    @Test
    void refreshDocument_fallsBackToUrlId_whenMetaHasNoUrl() {
        // Outline's documents.info always carries `url` in practice, but the DTO field is nullable — a
        // tolerant reader must still produce a usable (if short) slug rather than null.
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1"))
                .thenReturn(
                        Optional.of(meta("doc-1", T2)) // url is null; urlId is "doc-1"
                        );
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        verify(documentRepository).saveAndFlush(argThat(d -> "doc-1".equals(d.getSlug())));
    }

    @Test
    void refreshDocument_vanishedUpstream_tombstonesTheMirroredRow() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        inMirror(row);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.empty());

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getBodyMarkdown()).isNull();
    }

    @Test
    void shouldMarkADeletedCollectionAndClearItsDocuments() {
        applyDeletion(Resource.COLLECTION, COLLECTION_ID, T2);

        verify(erasure).collectionDeletedInOutline(WORKSPACE, CONNECTION, COLLECTION_ID);
        assertThat(collection.getState()).isEqualTo(MirrorState.DELETED);
        assertThat(collection.getLastSyncError()).contains("deleted in Outline");
        verify(inbox).endAbout(WORKSPACE, IntegrationKind.OUTLINE, CONNECTION, Resource.COLLECTION.key(COLLECTION_ID));
    }

    /* Outline sent the notice of an archived document after the deletion, so the copy already has that time. */
    @Test
    void shouldClearACopyThatHasTheTimeOfTheDeletionAndKeepANewerOne() {
        OutlineDocument same = mirrored("doc-1");
        same.setBodyMarkdown("# same");
        same.setOutlineUpdatedAt(T2);
        OutlineDocument newer = mirrored("doc-2");
        newer.setBodyMarkdown("# newer");
        newer.setOutlineUpdatedAt(T2.plusMillis(1));
        inMirror(same, newer);

        applyDeletion(Resource.DOCUMENT, "doc-1", T2);
        applyDeletion(Resource.DOCUMENT, "doc-2", T2);

        assertThat(same.isDeleted()).isTrue();
        assertThat(same.getBodyMarkdown()).isNull();
        assertThat(newer.isDeleted()).isFalse();
        assertThat(newer.getBodyMarkdown()).isEqualTo("# newer");
    }

    @Test
    void shouldEndTheWaitingEventsOfADeletedDocumentAndKeepItsVersion() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        row.setOutlineUpdatedAt(T1);
        inMirror(row);

        applyDeletion(Resource.DOCUMENT, "doc-1", T2);

        assertThat(row.getBodyMarkdown()).isNull();
        assertThat(row.getOutlineUpdatedAt()).isEqualTo(T2);
        verify(inbox).endAbout(WORKSPACE, IntegrationKind.OUTLINE, CONNECTION, Resource.DOCUMENT.key("doc-1"));
        verifyNoInteractions(outlineApiClient);
    }

    @Test
    void shouldChangeNothingWhenTheDataOfTheConnectionIsGone() {
        OutlineDocument row = mirrored("doc-1");
        row.setBodyMarkdown("# body");
        inMirror(row);
        when(locks.shareStored(WORKSPACE, IntegrationKind.OUTLINE, REF.teamId()))
                .thenReturn(false);

        applyDeletion(Resource.DOCUMENT, "doc-1", T2);

        assertThat(row.getBodyMarkdown()).isEqualTo("# body");
        verifyNoInteractions(inbox);
    }

    @Test
    void shouldTryADeletionAgainWhenAnotherWriteWins() {
        OutlineDocument lost = mirrored("doc-1");
        OutlineDocument current = mirrored("doc-1");
        current.setBodyMarkdown("# body");
        readsInTurn(lost, current);
        when(documentRepository.saveAndFlush(lost))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, "doc-1"));

        applyDeletion(Resource.DOCUMENT, "doc-1", T2);

        assertThat(current.getBodyMarkdown()).isNull();
        verify(documentRepository).saveAndFlush(current);
    }

    /* The row as each of two transactions reads it. */
    private void readsInTurn(OutlineDocument first, OutlineDocument second) {
        when(documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.of(first))
                .thenReturn(Optional.of(second));
    }

    private void applyDeletion(Resource type, String id, @Nullable Instant at) {
        new OutlineMirrorRetentionService(mirrorWriter(access()))
                .applyDeletion(new Removal(REF.grant().connection(), type, id, at), EventSteps.untracked());
    }

    @Test
    void export_capturesTimestampsAndCollaborators() {
        OutlineDocument previous = mirrored("doc-1");
        previous.setContentHash("stale-hash");
        previous.setOutlineUpdatedAt(T1);
        inMirror(previous);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(OutlineClientModels.document(
                        "doc-1",
                        null,
                        "Doc 1",
                        T1,
                        T2, // upstream changed → re-export
                        "doc-1",
                        null,
                        COLLECTION_ID,
                        OutlineClientModels.user("user-1", "Ada"),
                        OutlineClientModels.user("user-2", "Grace"),
                        List.of("user-1", "user-2", "user-3"),
                        null)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(previous.getBodyMarkdown()).isEqualTo("# fresh");
        assertThat(previous.getOutlineCreatedAt()).isEqualTo(T1);
        assertThat(previous.getOutlineUpdatedAt()).isEqualTo(T2);
        assertThat(previous.getCollaboratorSubjects()).containsExactlyInAnyOrder("user-1", "user-2", "user-3");
    }

    @Test
    void deletionRemovesTextAndAttribution() {
        OutlineDocument row = mirrored("doc-1");
        row.setTitle("Private title");
        row.setSlug("private-title");
        row.setCollectionSlug("private-collection");
        row.setParentDocumentId("parent");
        row.setBodyMarkdown("# body");
        row.setContentHash("hash");
        row.setCollaboratorSubjects(List.of("user-1", "user-3"));
        inMirror(row);

        service(10).refreshDocument(REF, "documents.delete", "doc-1", UNDATED, EventSteps.untracked());

        assertThat(row.isDeleted()).isTrue();
        assertThat(row.getTitle()).isNull();
        assertThat(row.getSlug()).isNull();
        assertThat(row.getCollectionSlug()).isNull();
        assertThat(row.getParentDocumentId()).isNull();
        assertThat(row.getBodyMarkdown()).isNull();
        assertThat(row.getContentHash()).isNull();
        assertThat(row.getCollaboratorSubjects()).isEmpty();
    }

    @Test
    void onlyANewerDocumentCanReplaceADeletion() {
        var row = mirrored("doc-1");
        row.setOutlineUpdatedAt(T1);
        row.setDeletedAt(T2);
        inMirror(row);
        var writer = mirrorWriter(access());
        writer.upsertDocument(REF, "doc-1", T1, doc -> doc.setTitle("stale"), EventSteps.untracked());
        assertThat(row.getTitle()).isNull();
        verify(documentRepository, never()).saveAndFlush(any());

        when(collectionRepository.shareForWrite(WORKSPACE, CONNECTION, COLLECTION_ID, false))
                .thenReturn(Optional.of(1L));
        writer.upsertDocument(REF, "doc-1", T2, doc -> doc.setTitle("restored"), EventSteps.untracked());
        assertThat(row.getTitle()).isEqualTo("restored");
    }

    @Test
    void shouldLeaveDeletionMarkersAloneWhenTheGrantEnds() {
        when(locks.hold(WORKSPACE, ConnectionFencingToken.from(REF.grant()))).thenReturn(Optional.empty());

        assertThat(mirrorWriter(access()).dropStaleTombstones(REF, T1, EventSteps.untracked()))
                .isZero();

        verify(documentRepository, never()).deleteByWorkspaceIdAndDeletedAtBefore(anyLong(), any());
    }

    @Test
    void collectionAddedDuringTheCatalogReadWaitsForItsOwnCheckWithoutAnAccessError() {
        when(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(WORKSPACE))
                .thenReturn(List.of());
        var sync = service(10);
        sync.syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getLastSyncError()).isNull();
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        verify(outlineApiClient, never()).listDocuments(anyString(), anyString(), anyString(), any());

        sync.syncPendingCollections(REF, null);
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verify(memberships).store(eq(REF), eq(collection.selection()), eq(T2), any(), any());
    }

    @Test
    void firstPendingReadChecksTheCatalogAndMembersEvenWhenTheConnectionAlreadySynced() {
        assertThat(collection.getReadersSyncedAt()).isNull();
        service(10).syncPendingCollections(REF, null);

        assertThat(collection.getReadersSyncedAt()).isEqualTo(T2);
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verify(memberships).store(eq(REF), eq(collection.selection()), eq(T2), any(), any());
    }

    @Test
    void firstPendingReadDoesNotCompleteWhenTheCollectionIsHidden() {
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                .thenReturn(List.of());
        service(10).syncPendingCollections(REF, null);

        assertThat(collection.getReadersSyncedAt()).isNull();
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        verify(outlineApiClient, never()).listDocuments(anyString(), anyString(), anyString(), any());
        verifyNoInteractions(memberships);
    }

    @Test
    void syncPendingCollections_makesNoApiCallsWhenNothingIsPending() {
        when(collectionRepository.findForSync(WORKSPACE, CONNECTION, MirrorState.ENABLED))
                .thenReturn(List.of());

        service(10).syncPendingCollections(REF, null);

        verify(outlineApiClient, never()).listCollections(anyString(), anyString(), any(LimitWaits.class));
        verify(outlineApiClient, never()).listDocuments(anyString(), anyString(), anyString(), any());
    }

    /* Somebody restored it from the archive after the live list and before the archived list, so it is in neither. */
    @Test
    void shouldKeepADocumentThatIsInNoListAndThatOutlineStillHas() {
        OutlineDocument row = vanished("doc-1");
        outlineHas(OutlineClientModels.document("doc-1", COLLECTION_ID, T1, null));

        reconcile();

        assertThat(row.isDeleted()).isFalse();
        assertThat(row.getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }

    @Test
    void shouldKeepAVanishedDocumentThatMovedToAnotherMirroredCollection() {
        registerSecondCollection();
        OutlineDocument row = vanished("doc-1");
        outlineHas(OutlineClientModels.document("doc-1", COLLECTION_ID_B, T1, null));

        reconcile();

        assertThat(row.isDeleted()).isFalse();
    }

    @Test
    void shouldRemoveAVanishedDocumentThatNoSyncWouldList() {
        OutlineDocument draft = vanished("draft");
        OutlineDocument inTheTrash = vanished("trash");
        OutlineDocument movedAway = vanished("moved");
        inMirror(draft, inTheTrash, movedAway);
        outlineHas(OutlineClientModels.document("draft", COLLECTION_ID, null, null));
        outlineHas(OutlineClientModels.document("trash", COLLECTION_ID, T1, T2));
        outlineHas(OutlineClientModels.document("moved", "not-mirrored", T1, null));

        reconcile();

        assertThat(Stream.of(draft, inTheTrash, movedAway))
                .allSatisfy(row -> assertThat(row.getBodyMarkdown()).isNull());
    }

    @Test
    void shouldKeepAVanishedDocumentWhenOutlineDoesNotAnswerForIt() {
        OutlineDocument row = vanished("doc-1");
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", "doc-1"))
                .thenThrow(new OutlineApiException("Outline is down"));

        reconcile();

        assertThat(row.isDeleted()).isFalse();
        assertThat(collection.getLastSyncError()).isNotNull();
    }

    @Test
    void shouldStopAtTheNextVanishedDocumentWhenTheJobIsCancelled() {
        OutlineDocument first = vanished("doc-1");
        OutlineDocument second = vanished("doc-2");
        inMirror(first, second);
        var asked = new AtomicInteger();
        when(outlineApiClient.findReadableDocument(eq(SERVER_URL), eq("token"), anyString()))
                .thenAnswer(call -> {
                    asked.incrementAndGet();
                    return Optional.empty();
                });
        SyncExecutionHandle handle = mock(SyncExecutionHandle.class);
        when(handle.isCancellationRequested()).thenAnswer(call -> asked.get() > 0);

        service(10).syncWorkspace(REF, handle, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(Stream.of(first, second).filter(OutlineDocument::isDeleted)).hasSize(1);
        assertThat(asked).hasValue(1);
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
    }

    @Test
    void shouldFinishClearingACollectionWhenTheKeyChangesAfterTheMark() {
        when(collectionRepository.saveAndFlush(collection)).thenAnswer(call -> {
            assertThat(collection.getState()).isEqualTo(MirrorState.DELETED);
            connected(generations(REF.grant().lifecycleGeneration(), REF.grant().credentialGeneration() + 1));
            lenient()
                    .when(locks.share(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                    .thenReturn(false);
            return collection;
        });
        var retention = new OutlineMirrorRetentionService(mirrorWriter(access()));

        retention.clearDeletedCollection(new Cleanup(REF, collection), EventSteps.untracked());

        assertThat(access().isCurrent(REF)).isFalse();
        verify(inbox).endAbout(WORKSPACE, IntegrationKind.OUTLINE, CONNECTION, Resource.COLLECTION.key(COLLECTION_ID));
        verify(erasure).collectionDeletedInOutline(WORKSPACE, CONNECTION, COLLECTION_ID);
    }

    @ParameterizedTest
    @EnumSource(MirrorState.class)
    void shouldClearACollectionWhoseDeletionWasNotReported(MirrorState before) {
        collection.setState(before);
        // As in the database: only an enabled collection is synced.
        lenient()
                .when(collectionRepository.findForSync(WORKSPACE, CONNECTION, MirrorState.ENABLED))
                .thenAnswer(call -> collection.isEnabled() ? List.of(collection) : List.of());
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                .thenReturn(List.of());
        lenient()
                .when(outlineApiClient.collectionDeleted(SERVER_URL, "token", COLLECTION_ID))
                .thenReturn(Deletion.YES);

        reconcile();

        verify(erasure).collectionDeletedInOutline(WORKSPACE, CONNECTION, COLLECTION_ID);
        assertThat(collection.getState()).isEqualTo(MirrorState.DELETED);
        assertThat(collection.getSyncStatus())
                .isEqualTo(before == MirrorState.DELETED ? SyncStatus.PENDING : SyncStatus.COMPLETE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepTheDocumentsOfACollectionThatIsOnlyHidden(boolean outlineFails) {
        collection.recordAccess(collection.selection(), T1, "read");
        OutlineDocument row = vanished("doc-1");
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                .thenReturn(List.of());
        var question = when(outlineApiClient.collectionDeleted(SERVER_URL, "token", COLLECTION_ID));
        if (outlineFails) question.thenThrow(new OutlineApiException("Outline is down"));
        else question.thenReturn(Deletion.UNKNOWN);

        reconcile();

        assertThat(row.getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getState()).isEqualTo(MirrorState.ENABLED);
        assertThat(collection.getLastSyncError()).isNotNull();
        assertThat(collection.getReadersSyncedAt()).isNull();
    }

    @Test
    void shouldLeaveThePreviousProofToExpireAndRetryAFailedCollectionEvent() {
        collection.recordAccess(collection.selection(), T1, "read");
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.DELIVERY))
                .thenThrow(new OutlineApiException("Outline is down"));
        var sync = service(10);

        assertThatThrownBy(() -> sync.refreshCollectionCatalog(REF, TestEventAttempt.receivedAt(T2)))
                .isInstanceOf(MirrorRead.Failure.class);
        assertThat(collection.getReadersSyncedAt()).isEqualTo(T1);
        verify(collectionRepository, never()).saveAndFlush(any());
    }

    private void reconcile() {
        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());
    }

    /* A mirrored document that no list of Outline has. */
    private OutlineDocument vanished(String id) {
        OutlineDocument row = mirrored(id);
        row.setBodyMarkdown("# body");
        inMirror(row);
        return row;
    }

    private void outlineHas(OutlineDocumentModel document) {
        when(outlineApiClient.findReadableDocument(SERVER_URL, "token", Objects.requireNonNull(document.getId())))
                .thenReturn(Optional.of(document));
    }

    private OutlineCollection registerSecondCollection() {
        OutlineCollection collectionB = new OutlineCollection();
        collectionB.setId(56L);
        collectionB.setWorkspaceId(WORKSPACE);
        collectionB.setConnectionId(CONNECTION);
        collectionB.setCollectionId(COLLECTION_ID_B);
        collectionB.setState(MirrorState.ENABLED);
        collectionB.setSyncStatus(SyncStatus.PENDING);

        when(collectionRepository.findForSync(WORKSPACE, CONNECTION, MirrorState.ENABLED))
                .thenReturn(List.of(collection, collectionB));
        when(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(WORKSPACE))
                .thenReturn(List.of(collection, collectionB));
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WORKSPACE, CONNECTION, COLLECTION_ID_B))
                .thenReturn(Optional.of(collectionB));
        lenient()
                .when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(
                        WORKSPACE, CONNECTION, COLLECTION_ID_B))
                .thenReturn(Optional.of(collectionB));
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                .thenReturn(List.of(
                        OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", null, null, null),
                        OutlineClientModels.collection(COLLECTION_ID_B, "Eng", "col2", null, null, null)));
        return collectionB;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemoveAVanishedDocumentWhenAnotherCollectionCannotBeRead(boolean invisible) {
        var readable = registerSecondCollection();
        var vanished = mirrored("vanished");
        vanished.setCollectionId(COLLECTION_ID_B);
        vanished.setBodyMarkdown("remove");
        vanished.setCreatedBySubject("author");
        inMirror(vanished);
        if (invisible) {
            when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                    .thenReturn(
                            List.of(OutlineClientModels.collection(COLLECTION_ID_B, "Eng", "col2", null, null, null)));
        } else {
            when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                    .thenThrow(new OutlineApiException("Listing unavailable"));
        }
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getLastSyncError()).isNotNull();
        assertThat(readable.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(vanished.isDeleted()).isTrue();
        assertThat(vanished.getBodyMarkdown()).isNull();
        assertThat(vanished.getCreatedBySubject()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPreserveTheMoveWhenEitherItsWriteOrAnEarlierWriteFails(boolean failEarlier) {
        var former = registerSecondCollection();
        var moved = mirrored("moved");
        moved.setCollectionId(COLLECTION_ID_B);
        moved.setBodyMarkdown("retain");
        moved.setContentHash("original");
        moved.setCreatedBySubject("author");
        moved.setOutlineUpdatedAt(T1);
        inMirror(moved);
        if (!failEarlier) {
            // The failed transactions do not mutate the stored row.
            when(documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(WORKSPACE, CONNECTION, "moved"))
                    .thenAnswer(call -> Optional.of(mirrored("moved")));
        }
        when(locks.tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(false);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(failEarlier ? List.of(meta("other", T2), meta("moved", T2)) : List.of(meta("moved", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", failEarlier ? "other" : "moved"))
                .thenReturn("replacement");
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        // Two tries at once, and two more at the end of the pass.
        verify(locks, times(4)).tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant()));
        verify(documentRepository, never()).saveAndFlush(any());
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(former.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(moved.getBodyMarkdown()).isEqualTo("retain");
        assertThat(moved.getCreatedBySubject()).isEqualTo("author");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPreserveTheMoveWhenAnEarlierExportFailsOrConsumesTheLastBudgetUnit(boolean exportFails) {
        var former = registerSecondCollection();
        var moved = mirrored("moved");
        moved.setCollectionId(COLLECTION_ID_B);
        moved.setBodyMarkdown("retain");
        moved.setCreatedBySubject("author");
        inMirror(moved);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("other", T2), meta("moved", T2)));
        var export = when(outlineApiClient.exportDocument(SERVER_URL, "token", "other"));
        if (exportFails) export.thenThrow(new OutlineApiException("Export unavailable"));
        else export.thenReturn("other body");
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());

        service(1).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, never()).exportDocument(SERVER_URL, "token", "moved");
        assertThat(former.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(moved.getBodyMarkdown()).isEqualTo("retain");
        assertThat(moved.getCreatedBySubject()).isEqualTo("author");
        assertThat(moved.isDeleted()).isFalse();
    }

    @Test
    void syncWorkspace_multiCollectionPartialFailure_collectionBStillSyncsWhileACarriesTheError() {
        var collectionB = registerSecondCollection();
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenThrow(new OutlineApiException("collection A is unreachable"));
        when(outlineApiClient.listCollectionDocuments(SERVER_URL, "token", COLLECTION_ID_B))
                .thenReturn(List.of());
        when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-b", T1).collectionId(COLLECTION_ID_B)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-b")).thenReturn("# b body");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        // The service's own documented resilience claim: one collection's API failure never blocks the rest.
        assertThat(collection.getLastSyncError()).isEqualTo("collection A is unreachable");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING); // never reached a clean pass
        assertThat(collectionB.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(collectionB.getLastSyncError()).isNull();
    }

    @Test
    void syncPendingCollections_rateLimit_abortsThePassWithoutMarkingComplete() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenThrow(new ThrottleException(Instant.now().plusSeconds(600)));

        service(10).syncPendingCollections(REF, null);

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
    }

    @Test
    void refreshDocument_optimisticLockConflict_retriesInAFreshTransactionThenSucceeds() {
        // The retry must be a whole new unit of work, not a second save inside the failed one: an
        // optimistic-lock failure marks its transaction rollback-only, so a same-transaction retry could
        // never commit. Re-running re-reads the row at the winner's version and re-applies our mutation.
        OutlineDocument stale = mirrored("doc-1");
        stale.setId(99L);
        stale.setVersion(0L);
        OutlineDocument currentInDb = mirrored("doc-1");
        currentInDb.setId(99L);
        currentInDb.setVersion(5L);
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.of(OutlineDocumentSnapshot.of(stale)));
        // First read hands back our snapshot's row; the retry's read sees what the winner committed.
        when(documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.of(stale))
                .thenReturn(Optional.of(currentInDb));
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L))
                .thenAnswer(inv -> inv.getArgument(0));

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        verify(documentRepository, times(2)).saveAndFlush(any());
        // The mutation landed on the row as the winner left it — not on our stale copy.
        assertThat(currentInDb.getVersion()).isEqualTo(5L);
        assertThat(currentInDb.getBodyMarkdown()).isEqualTo("# fresh");
        // The export is NOT repeated: the replay is a pure re-application of the payload we already have.
        verify(outlineApiClient, times(1)).exportDocument(SERVER_URL, "token", "doc-1");
    }

    @Test
    void refreshDocument_optimisticLockConflict_bothAttemptsFail_reachesTheInboxWhichTriesAgain() {
        OutlineDocument row = mirrored("doc-1");
        row.setId(99L);
        inMirror(row);
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L));

        assertThatThrownBy(() ->
                        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        verify(documentRepository, times(2)).saveAndFlush(any());
    }

    @Test
    void refreshDocument_optimisticLockConflict_rowVanishedDuringRetry_skipsWithoutThrowing() {
        OutlineDocument row = mirrored("doc-1");
        row.setId(99L);
        when(documentRepository.findSnapshotByDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.of(OutlineDocumentSnapshot.of(row)));
        // The row was hard-deleted (e.g. its collection was removed from the mirror) between our conflict
        // and our retry: the retry's re-read finds nothing, so the upsert re-creates it rather than
        // resurrecting a stale version — and above all it does not throw.
        when(documentRepository.findByWorkspaceIdAndConnectionIdAndDocumentId(WORKSPACE, CONNECTION, "doc-1"))
                .thenReturn(Optional.of(row))
                .thenReturn(Optional.empty());
        when(outlineApiClient.getDocumentInfo(SERVER_URL, "token", "doc-1")).thenReturn(Optional.of(meta("doc-1", T2)));
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# fresh");
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L))
                .thenAnswer(inv -> inv.getArgument(0));

        service(10).refreshDocument(REF, "documents.update", "doc-1", UNDATED, EventSteps.untracked());

        // The retry re-created the vanished row: the second, successful save carries the freshly
        // exported body and is not a tombstone — proving it rebuilt from the export rather than
        // re-persisting the stale pre-conflict entity.
        ArgumentCaptor<OutlineDocument> saved = ArgumentCaptor.forClass(OutlineDocument.class);
        verify(documentRepository, times(2)).saveAndFlush(saved.capture());
        OutlineDocument recreated = saved.getAllValues().get(1);
        assertThat(recreated.getBodyMarkdown()).isEqualTo("# fresh");
        assertThat(recreated.isDeleted()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLeaveTheCollectionPendingAndSkipTheSweepWhenBothGrantLocksFail(boolean archived) {
        var unseen = mirrored("unseen");
        inMirror(unseen);
        collection.setSyncStatus(SyncStatus.COMPLETE);
        when(locks.tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(false);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(archived ? List.of() : List.of(meta("doc-1", T2)));
        if (archived) {
            when(outlineApiClient.listArchivedDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                    .thenReturn(List.of(archivedMeta("doc-1", T1, T2)));
        }
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# body");

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        // Two tries at once, and two more at the end of the pass.
        verify(locks, times(4)).tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant()));
        verify(collectionRepository, never()).shareForWrite(anyLong(), anyLong(), anyString(), eq(false));
        verify(documentRepository, never()).saveAndFlush(any());
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
        assertThat(unseen.isDeleted()).isFalse();
    }

    /* The lock of a workspace or a connection is short. Without the second try the document waits for the next pass. */
    @Test
    void shouldStoreADocumentInTheSamePassWhenALockSkippedItFirst() {
        var other = registerSecondCollection();
        SyncExecutionHandle handle = mock(SyncExecutionHandle.class);
        when(locks.tryShare(WORKSPACE, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(false, false, true);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T1)));
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.exportDocument(SERVER_URL, "token", "doc-1")).thenReturn("# body");

        service(10).syncWorkspace(REF, handle, SyncJobType.RECONCILIATION, EventSteps.untracked());

        ArgumentCaptor<OutlineDocument> saved = ArgumentCaptor.forClass(OutlineDocument.class);
        verify(documentRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getBodyMarkdown()).isEqualTo("# body");
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        assertThat(other.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        var order = inOrder(outlineApiClient);
        order.verify(outlineApiClient).listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB);
        order.verify(outlineApiClient).listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB);
        order.verify(outlineApiClient).listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB);
        // The job counts each collection once and says nothing about the first try.
        verify(handle).progress(eq(1), eq(2), any());
        verify(handle).progress(eq(2), eq(2), any());
        verify(handle, never()).reportWarnings(any());
    }

    @Test
    void shouldRemoveAVanishedDocumentInTheSamePassWhenItLostItsWriteFirst() {
        var vanished = mirrored("vanished");
        inMirror(vanished);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L))
                .thenAnswer(inv -> inv.getArgument(0));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(documentRepository, times(3)).saveAndFlush(vanished);
        assertThat(vanished.isDeleted()).isTrue();
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }

    /* An event has no pass of its own that comes back, so the status of the collection must carry the work on. */
    @Test
    void shouldLeaveTheCollectionPendingWhenAVanishedDocumentLosesEachWriteOfAnEvent() {
        var vanished = mirrored("vanished");
        inMirror(vanished);
        // Not PENDING at the start, so that the pass has to write it.
        collection.setSyncStatus(SyncStatus.COMPLETE);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.DELIVERY))
                .thenReturn(List.of());
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L));

        service(10).syncWorkspace(REF, TestEventAttempt.receivedAt(T2));

        // Two tries at once, and two more at the end of the pass.
        verify(documentRepository, times(4)).saveAndFlush(vanished);
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
    }

    /* A lost PENDING would leave the collection COMPLETE, and no later job would look for the document. */
    @Test
    void shouldFailTheEventWhenTheStatusOfACollectionLosesEachWrite() {
        inMirror(mirrored("vanished"));
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.DELIVERY))
                .thenReturn(List.of());
        when(documentRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineDocument.class, 99L));
        // The names of the collection are stored first. Only the status after them loses.
        when(collectionRepository.saveAndFlush(any()))
                .thenAnswer(inv -> inv.getArgument(0))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineCollection.class, 55L));

        var sync = service(10);
        assertThatThrownBy(() -> sync.syncWorkspace(REF, TestEventAttempt.receivedAt(T2)))
                .as("the inbox delivers the event again")
                .isInstanceOfSatisfying(
                        ObjectOptimisticLockingFailureException.class,
                        lost -> assertThat(lost.getPersistentClassName()).isEqualTo(OutlineCollection.class.getName()));
    }

    @Test
    void shouldFailTheJobWhenItCannotStoreACollectionWithdrawal() {
        collection.recordAccess(collection.selection(), T1, "read");
        when(outlineApiClient.listCollections(SERVER_URL, "token", LimitWaits.JOB))
                .thenReturn(List.of());
        when(collectionRepository.saveAndFlush(same(collection)))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineCollection.class, 55L));

        var sync = service(10);
        assertThatThrownBy(() -> sync.syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked()))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        verify(collectionRepository, times(2)).saveAndFlush(same(collection));
    }

    @Test
    void shouldSyncTheOtherCollectionsOfAJobWhenTheStatusOfOneLosesEachWrite() {
        var other = registerSecondCollection();
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID_B, LimitWaits.JOB))
                .thenReturn(List.of());
        when(collectionRepository.saveAndFlush(same(collection)))
                .thenReturn(collection)
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineCollection.class, 55L));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(other.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }

    @Test
    void syncWorkspace_collectionOptimisticLockConflict_retriesOnceThenSucceeds() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of());
        when(collectionRepository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(OutlineCollection.class, 55L))
                .thenAnswer(inv -> inv.getArgument(0));

        service(10).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        // The catalog write lost its race and was replayed; the pass still completes the collection.
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }

    /*
     * Cancellation is checked per document, not just between collections, so a job cancelled while inside a
     * single large collection stops promptly rather than exporting up to the whole export budget of
     * documents after the admin pressed Cancel.
     */
    @Test
    void cancellationMidCollection_stopsExportingAtTheNextDocument() {
        SyncExecutionHandle handle = mock(SyncExecutionHandle.class);
        AtomicInteger polls = new AtomicInteger();
        // false for the collection-loop check and for doc-1, true from doc-2 onwards.
        when(handle.isCancellationRequested()).thenAnswer(inv -> polls.getAndIncrement() >= 2);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T1), meta("doc-2", T1), meta("doc-3", T1), meta("doc-4", T1)));
        when(outlineApiClient.exportDocument(anyString(), anyString(), anyString()))
                .thenReturn("# body");

        service(500).syncWorkspace(REF, handle, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, times(1)).exportDocument(SERVER_URL, "token", "doc-1");
        verify(outlineApiClient, never()).exportDocument(SERVER_URL, "token", "doc-2");
        verify(outlineApiClient, never()).exportDocument(SERVER_URL, "token", "doc-3");
    }

    /*
     * An aborted enumeration is an incomplete one, so it must take the same exit a budget-exhausted pass
     * takes: PENDING (so a later job resumes it), never COMPLETE, and above all never the
     * tombstone-by-absence sweep — its seen set is short by every document it did not reach.
     */
    @Test
    void cancellationMidCollection_leavesThePassPending_andTombstonesNothing() {
        // Start from COMPLETE so PENDING has to be written by the abort rather than merely left in place.
        collection.setSyncStatus(SyncStatus.COMPLETE);
        OutlineDocument reached = mirrored("doc-1");
        reached.setBodyMarkdown("# one");
        reached.setContentHash("hash-1");
        reached.setOutlineUpdatedAt(T1);
        // Mirrored, upstream, but never enumerated because the cancel landed first. A pass that wrongly
        // counted as clean would read it as vanished and tombstone it.
        OutlineDocument unreached = mirrored("doc-4");
        unreached.setBodyMarkdown("# four");
        unreached.setContentHash("hash-4");
        unreached.setOutlineUpdatedAt(T1);
        inMirror(reached, unreached);

        SyncExecutionHandle handle = mock(SyncExecutionHandle.class);
        AtomicInteger polls = new AtomicInteger();
        when(handle.isCancellationRequested()).thenAnswer(inv -> polls.getAndIncrement() >= 2);
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T2), meta("doc-4", T2)));
        when(outlineApiClient.exportDocument(anyString(), anyString(), anyString()))
                .thenReturn("# body");

        service(500).syncWorkspace(REF, handle, SyncJobType.RECONCILIATION, EventSteps.untracked());

        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(collection.getDocumentsSyncedAt()).isNull();
        assertThat(unreached.isDeleted()).isFalse();
        assertThat(unreached.getBodyMarkdown()).isEqualTo("# four");
        verify(documentRepository, never()).saveAndFlush(argThat(OutlineDocument::isDeleted));
    }

    /* Without a handle (scheduled tick, webhook, targeted kick) nothing is interruptible and the pass completes. */
    @Test
    void withoutAHandle_everyDocumentIsStillExported() {
        when(outlineApiClient.listDocuments(SERVER_URL, "token", COLLECTION_ID, LimitWaits.JOB))
                .thenReturn(List.of(meta("doc-1", T1), meta("doc-2", T1), meta("doc-3", T1)));
        when(outlineApiClient.exportDocument(anyString(), anyString(), anyString()))
                .thenReturn("# body");

        service(500).syncWorkspace(REF, null, SyncJobType.RECONCILIATION, EventSteps.untracked());

        verify(outlineApiClient, times(3)).exportDocument(anyString(), anyString(), anyString());
        assertThat(collection.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
    }
}
