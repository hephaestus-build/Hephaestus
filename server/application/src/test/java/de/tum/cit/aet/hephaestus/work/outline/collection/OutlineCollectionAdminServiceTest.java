package de.tum.cit.aet.hephaestus.work.outline.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient.PageReader;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlinePermission;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.workspaces.resource.VisibilityClass;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Deterministic unit tests for {@link OutlineCollectionAdminService} (all collaborators mocked; the
 * async kick runs synchronously through a same-thread executor). Each test pins one contract of the
 * admin control plane: live verification on register, idempotency on the natural key, the
 * resume-resets-PENDING rule, the delete-erases-documents rule, and the candidates' mirrored flag.
 */
class OutlineCollectionAdminServiceTest extends BaseUnitTest {

    private static final long WS = 7L;
    private static final long CONNECTION_ID = 42L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final DocumentGrant REF = new DocumentGrant(
            WS, "team-1", SERVER_URL, new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 3L, 7L));
    private static final String TOKEN = "outline-token";
    private static final String COLLECTION_ID = "col-1";

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();

    @Mock
    private ConnectionLocks locks;

    @Mock
    private OutlineCollectionRepository collectionRepository;

    @Mock
    private OutlineDocumentRepository documentRepository;

    @Mock
    private OutlineDocumentErasure documentErasure;

    @Mock
    private OutlineApiClient outlineApiClient;

    @Mock
    private SyncRuns syncRuns;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();

    private boolean inTransaction;

    private final TransactionOperations transactions = new TransactionOperations() {
        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            inTransaction = true;
            try {
                return TransactionOperations.withoutTransaction().execute(action);
            } finally {
                inTransaction = false;
            }
        }
    };

    private OutlineCollectionAdminService service() {
        lenient().when(locks.share(WS, REF.connection())).thenReturn(true);

        workspaces.connect(OutlineClientFixture.connection(REF), TOKEN);
        lenient().when(collectionRepository.save(any(OutlineCollection.class))).thenAnswer(invocation -> {
            OutlineCollection saved = invocation.getArgument(0);
            if (saved.getId() == null) saved.setId(41L);
            return saved;
        });
        var access = new OutlineConnectionResolver(
                workspaces.query(),
                workspaces,
                new OutlineOriginPolicy(Set.of(SERVER_URL)),
                mock(ConnectionProblemRecorder.class));
        return new OutlineCollectionAdminService(
                access,
                locks,
                transactions,
                collectionRepository,
                documentRepository,
                documentErasure,
                OutlineClientFixture.content(access, outlineApiClient),
                syncRuns,
                eventPublisher,
                journal);
    }

    private OutlineCollection registeredRow(MirrorState state, SyncStatus syncStatus) {
        OutlineCollection row = new OutlineCollection();
        row.setId(41L);
        row.setWorkspaceId(WS);
        row.setConnectionId(CONNECTION_ID);
        row.setCollectionId(COLLECTION_ID);
        row.setName("Design");
        row.setState(state);
        row.setSyncStatus(syncStatus);
        return row;
    }

    private void stubLiveCollections(OutlineCollectionModel... collections) {
        when(outlineApiClient.listCollections(eq(SERVER_URL), eq(TOKEN), any(PageReader.class)))
                .thenReturn(List.of(collections));
    }

    /** The candidates path runs under the bounded interactive page budget (5 pages), not the sync cap. */
    private void stubCandidateCollections(OutlineCollectionModel... collections) {
        when(outlineApiClient.listCollections(SERVER_URL, TOKEN, 5)).thenReturn(List.of(collections));
    }

    @Test
    void register_verifiesAgainstLiveList_capturesCatalogFields_andKicksTargetedSync() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());
        Instant requested = Instant.parse("2026-01-02T03:04:05Z");
        when(collectionRepository.databaseNow()).thenReturn(requested);
        stubLiveCollections(
                OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", "#F00", "ruler", "Design team docs")
                        .permission(OutlinePermission.READ_WRITE));

        OutlineCollectionAdminService.RegistrationOutcome outcome = service.register(WS, COLLECTION_ID);

        assertThat(outcome.created()).isTrue();
        assertThat(outcome.collection().collectionId()).isEqualTo(COLLECTION_ID);
        assertThat(outcome.collection().name()).isEqualTo("Design");
        assertThat(outcome.collection().urlId()).isEqualTo("col1");
        assertThat(outcome.collection().state()).isEqualTo(MirrorState.ENABLED);
        assertThat(outcome.collection().syncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(outcome.collection().documentCount()).isZero();
        assertThat(outcome.collection().description()).isEqualTo("Design team docs");

        ArgumentCaptor<OutlineCollection> saved = ArgumentCaptor.forClass(OutlineCollection.class);
        verify(collectionRepository).save(saved.capture());
        assertThat(saved.getValue().getReaders().getReadersSyncedAt()).isEqualTo(requested);
        assertThat(saved.getValue().getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.WORKSPACE);
        assertThat(saved.getValue().getWorkspaceId()).isEqualTo(WS);
        assertThat(saved.getValue().getConnectionId()).isEqualTo(CONNECTION_ID);
        assertThat(saved.getValue().getColor()).isEqualTo("#F00");
        assertThat(saved.getValue().getIcon()).isEqualTo("ruler");
        assertThat(saved.getValue().getDescription()).isEqualTo("Design team docs");

        verify(syncRuns).sourceAdded(WS, CONNECTION_ID, IntegrationKind.OUTLINE);
    }

    @Test
    void shouldDiscardTheCatalogAfterDisconnectDuringRegistration() {
        var service = service();
        when(outlineApiClient.listCollections(eq(SERVER_URL), eq(TOKEN), any(PageReader.class)))
                .thenAnswer(call -> {
                    when(locks.share(WS, REF.connection())).thenReturn(false);
                    return List.of(OutlineClientModels.collection(
                            COLLECTION_ID, "Design", "col1", "#F00", "ruler", "Design team docs"));
                });

        assertThatThrownBy(() -> service.register(WS, COLLECTION_ID)).isInstanceOf(ConnectionEndedException.class);
        verify(collectionRepository, never()).save(any());
        verifyNoInteractions(syncRuns);
    }

    @Test
    void register_existingRow_isIdempotent_noLiveCallNoSaveNoKick() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE)));
        when(documentRepository.countByWorkspaceIdAndConnectionIdAndCollectionIdAndDeletedAtIsNull(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(5L);

        OutlineCollectionAdminService.RegistrationOutcome outcome = service.register(WS, COLLECTION_ID);

        assertThat(outcome.created()).isFalse();
        assertThat(outcome.collection().documentCount()).isEqualTo(5L);
        assertThat(workspaces.tokenReads()).isZero();
        verify(outlineApiClient, never()).listCollections(anyString(), anyString(), any(PageReader.class));
        verify(collectionRepository, never()).save(any());
        verifyNoInteractions(syncRuns);
    }

    @Test
    void register_unknownCollectionId_throws422Shape_andCreatesNothing() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());
        stubLiveCollections(OutlineClientModels.collection("other-id", "Other", null, null, null, null));

        assertThatThrownBy(() -> service.register(WS, COLLECTION_ID))
                .isInstanceOf(UnknownOutlineCollectionException.class);
        verify(collectionRepository, never()).save(any());
        verifyNoInteractions(syncRuns);
    }

    @Test
    void register_descriptionOverColumnWidth_isTruncatedAtTheBoundary() {
        // outline_collection.description is 2048 chars wide; a live description past that must be
        // clamped, not rejected or silently widened.
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());
        String overLongDescription = "d".repeat(2100);
        stubLiveCollections(
                OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", null, null, overLongDescription));

        service.register(WS, COLLECTION_ID);

        ArgumentCaptor<OutlineCollection> saved = ArgumentCaptor.forClass(OutlineCollection.class);
        verify(collectionRepository).save(saved.capture());
        assertThat(saved.getValue().getDescription()).hasSize(2048);
        assertThat(saved.getValue().getDescription()).isEqualTo(overLongDescription.substring(0, 2048));
    }

    @Test
    void register_withoutActiveConnection_isNotFound() {
        OutlineCollectionAdminService service = service();
        workspaces.disconnect(WS);

        assertThatThrownBy(() -> service.register(WS, COLLECTION_ID)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void pause_freezesWithoutKick_andKeepsSyncStatus() {
        OutlineCollectionAdminService service = service();
        var row = registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE);
        row.getReaders().confirmedPublic(0L, Instant.now());
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(row));

        OutlineCollectionDTO dto = service.updateState(WS, COLLECTION_ID, MirrorState.PAUSED);

        assertThat(row.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.UNPROVEN);
        assertThat(dto.state()).isEqualTo(MirrorState.PAUSED);
        assertThat(dto.syncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verifyNoInteractions(syncRuns);
    }

    /** The job reads the collection in its own transaction, so it must not start before the resume is committed. */
    @Test
    void shouldAskForASyncOnlyAfterTheResumeIsCommitted() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(registeredRow(MirrorState.PAUSED, SyncStatus.COMPLETE)));
        doAnswer(call -> {
                    assertThat(inTransaction).isFalse();
                    return null;
                })
                .when(syncRuns)
                .sourceAdded(WS, CONNECTION_ID, IntegrationKind.OUTLINE);

        OutlineCollectionDTO dto = service.updateState(WS, COLLECTION_ID, MirrorState.ENABLED);

        assertThat(dto.state()).isEqualTo(MirrorState.ENABLED);
        assertThat(dto.syncStatus()).isEqualTo(SyncStatus.PENDING);
        verify(syncRuns).sourceAdded(WS, CONNECTION_ID, IntegrationKind.OUTLINE);
    }

    @Test
    void updateState_sameState_isIdempotentNoSaveNoKick() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(registeredRow(MirrorState.PAUSED, SyncStatus.COMPLETE)));

        OutlineCollectionDTO dto = service.updateState(WS, COLLECTION_ID, MirrorState.PAUSED);

        assertThat(dto.state()).isEqualTo(MirrorState.PAUSED);
        verify(collectionRepository, never()).save(any());
        verifyNoInteractions(syncRuns);
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @ParameterizedTest
    @EnumSource(
            value = MirrorState.class,
            names = {"ENABLED", "PAUSED"})
    void updateState_collectionDeletedInOutline_isRefusedAndStaysDeleted(MirrorState target) {
        OutlineCollectionAdminService service = service();
        OutlineCollection row = registeredRow(MirrorState.DELETED, SyncStatus.COMPLETE);
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(row));

        assertThatThrownBy(() -> service.updateState(WS, COLLECTION_ID, target))
                .isInstanceOf(UnknownOutlineCollectionException.class);

        assertThat(row.getState()).isEqualTo(MirrorState.DELETED);
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void updateState_unknownCollection_isNotFound() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateState(WS, COLLECTION_ID, MirrorState.PAUSED))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void delete_erasesTheCollectionsDocuments_andTheRegistryRow() {
        OutlineCollectionAdminService service = service();
        OutlineCollection row = registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE);
        when(collectionRepository.lockForRemoval(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(7L));
        when(collectionRepository.findById(7L)).thenReturn(Optional.of(row));

        service.delete(WS, COLLECTION_ID);

        verify(documentErasure).eraseCollection(WS, CONNECTION_ID, COLLECTION_ID);
        verify(collectionRepository).delete(row);
        // The document erasure stops only the turns that read the documents; the workspace's other turns run on.
        verify(eventPublisher, never()).publishEvent(new AgentContextChangedEvent(WS));
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.COLLECTION_ERASED,
                        Map.of(
                                "workspaceId",
                                WS,
                                "connectionId",
                                CONNECTION_ID,
                                "collectionId",
                                new NativeId(COLLECTION_ID))));
    }

    @Test
    void candidates_flagAlreadyMirroredRows() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(WS))
                .thenReturn(List.of(registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE)));
        stubCandidateCollections(
                OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", null, null, null),
                OutlineClientModels.collection("col-2", "Archive", "col2", null, null, null));

        List<OutlineCollectionCandidateDTO> candidates = service.listCandidates(WS);

        assertThat(candidates).hasSize(2);
        // Sorted by name: Archive before Design.
        assertThat(candidates.get(0).collectionId()).isEqualTo("col-2");
        assertThat(candidates.get(0).alreadyMirrored()).isFalse();
        assertThat(candidates.get(1).collectionId()).isEqualTo(COLLECTION_ID);
        assertThat(candidates.get(1).alreadyMirrored()).isTrue();
    }

    @Test
    void candidates_useTheBoundedInteractivePageBudget_notTheSyncCap() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdOrderByCreatedAtAsc(WS)).thenReturn(List.of());
        stubCandidateCollections(OutlineClientModels.collection(COLLECTION_ID, "Design", null, null, null, null));

        List<OutlineCollectionCandidateDTO> candidates = service.listCandidates(WS);

        assertThat(candidates).hasSize(1);
        // The interactive proxy must request exactly the 5-page budget (500 collections), never the
        // sync path's unbounded-ish safety cap.
        verify(outlineApiClient).listCollections(SERVER_URL, TOKEN, 5);
        verify(outlineApiClient, never()).listCollections(anyString(), anyString(), any(PageReader.class));
    }
}
