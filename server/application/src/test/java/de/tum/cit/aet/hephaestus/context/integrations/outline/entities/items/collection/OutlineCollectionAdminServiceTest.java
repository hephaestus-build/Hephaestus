package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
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
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Person;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.collection.AvailableCollectionsDTO.AvailableCollectionDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.MirrorState;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection.SyncStatus;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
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
import org.springframework.web.server.ResponseStatusException;

/**
 * Deterministic unit tests for {@link OutlineCollectionAdminService} (all collaborators mocked; the
 * async kick runs synchronously through a same-thread executor). Each test pins one contract of the
 * admin control plane: live verification on register, idempotency on the natural key, the
 * resume-resets-PENDING rule, the delete-erases-documents rule, and what the picker offers.
 */
class OutlineCollectionAdminServiceTest extends BaseUnitTest {

    private static final long WS = 7L;
    private static final long CONNECTION_ID = 42L;
    private static final String SERVER_URL = "https://outline.example.test";
    private static final Access REF = OutlineClientFixture.access(
            WS, "team-1", SERVER_URL, new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.OUTLINE, 3L, 7L));
    private static final WorkspaceConnectionRef SOURCE =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WS, "team-1", CONNECTION_ID);
    private static final String TOKEN = "outline-token";
    private static final String COLLECTION_ID = "col-1";

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();

    @Mock
    private ConnectionLocks locks;

    @Mock
    private OutlineCollectionRepository collectionRepository;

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
        lenient()
                .when(locks.share(WS, ConnectionFencingToken.from(REF.grant())))
                .thenReturn(true);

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
                OutlineClientFixture.sources(access),
                locks,
                transactions,
                collectionRepository,
                documentErasure,
                OutlineClientFixture.content(access, outlineApiClient),
                syncRuns,
                eventPublisher,
                journal,
                mock(OutlineMembershipRepository.class));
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

    @SuppressWarnings("unchecked")
    private OutlineCollection savedRow() {
        ArgumentCaptor<Iterable<OutlineCollection>> saved = ArgumentCaptor.forClass(Iterable.class);
        verify(collectionRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).hasSize(1);
        return saved.getValue().iterator().next();
    }

    private void stubLiveCollections(OutlineCollectionModel... collections) {
        when(outlineApiClient.listCollections(SERVER_URL, TOKEN, Person.REGISTRATION))
                .thenReturn(List.of(collections));
    }

    /** The candidates path runs under the bounded interactive page budget (5 pages), not the sync cap. */
    private void stubCandidateCollections(OutlineCollectionModel... collections) {
        when(outlineApiClient.listCollections(SERVER_URL, TOKEN, Person.PICKER)).thenReturn(List.of(collections));
    }

    @Test
    void register_verifiesAgainstLiveList_capturesCatalogFields_andKicksTargetedSync() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());
        stubLiveCollections(
                OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", "#F00", "ruler", "Design team docs"));

        // The unknown one beside it costs no second read of the catalog and does not stop the known one.
        service.register(WS, CONNECTION_ID, List.of(COLLECTION_ID, "unknown", COLLECTION_ID));

        verify(outlineApiClient, times(1)).listCollections(SERVER_URL, TOKEN, Person.REGISTRATION);
        OutlineCollection saved = savedRow();
        assertThat(saved.getWorkspaceId()).isEqualTo(WS);
        assertThat(saved.getConnectionId()).isEqualTo(CONNECTION_ID);
        assertThat(saved.getCollectionId()).isEqualTo(COLLECTION_ID);
        assertThat(saved.getName()).isEqualTo("Design");
        assertThat(saved.getUrlId()).isEqualTo("col1");
        assertThat(saved.getState()).isEqualTo(MirrorState.ENABLED);
        assertThat(saved.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        assertThat(saved.getColor()).isEqualTo("#F00");
        assertThat(saved.getIcon()).isEqualTo("ruler");
        assertThat(saved.getDescription()).isEqualTo("Design team docs");

        verify(syncRuns).sourceAdded(SOURCE);
    }

    @Test
    void shouldDiscardTheCatalogAfterDisconnectDuringRegistration() {
        var service = service();
        when(outlineApiClient.listCollections(SERVER_URL, TOKEN, Person.REGISTRATION))
                .thenAnswer(call -> {
                    when(locks.share(WS, ConnectionFencingToken.from(REF.grant())))
                            .thenReturn(false);
                    return List.of(OutlineClientModels.collection(
                            COLLECTION_ID, "Design", "col1", "#F00", "ruler", "Design team docs"));
                });

        assertThatThrownBy(() -> service.register(WS, CONNECTION_ID, List.of(COLLECTION_ID)))
                .isInstanceOf(ConnectionEndedException.class);
        verify(collectionRepository, never()).saveAll(any());
        verifyNoInteractions(syncRuns);
    }

    @Test
    void register_existingRow_isIdempotent_noLiveCallNoSaveNoKick() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE)));

        service.register(WS, CONNECTION_ID, List.of(COLLECTION_ID));

        assertThat(workspaces.tokenReads()).isZero();
        verify(outlineApiClient, never()).listCollections(anyString(), anyString(), eq(Person.REGISTRATION));
        verify(collectionRepository, never()).saveAll(any());
        verifyNoInteractions(syncRuns);
    }

    @Test
    void register_unknownCollectionId_createsNothing() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());
        stubLiveCollections(OutlineClientModels.collection("other-id", "Other", null, null, null, null));

        service.register(WS, CONNECTION_ID, List.of(COLLECTION_ID));

        verify(collectionRepository, never()).saveAll(any());
        verifyNoInteractions(syncRuns);
    }

    @Test
    void register_descriptionOverColumnWidth_isTruncatedAtTheBoundary() {
        // outline.collection.description is 2048 chars wide; a live description past that must be
        // clamped, not rejected or silently widened.
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.empty());
        String overLongDescription = "d".repeat(2100);
        stubLiveCollections(
                OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", null, null, overLongDescription));

        service.register(WS, CONNECTION_ID, List.of(COLLECTION_ID));

        assertThat(savedRow().getDescription()).isEqualTo(overLongDescription.substring(0, 2048));
    }

    @Test
    void register_withoutActiveConnection_isNotFound() {
        OutlineCollectionAdminService service = service();
        workspaces.disconnect(WS);

        assertThatThrownBy(() -> service.register(WS, CONNECTION_ID, List.of(COLLECTION_ID)))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void pause_freezesWithoutKick_andKeepsSyncStatus() {
        OutlineCollectionAdminService service = service();
        OutlineCollection row = registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE);
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(row));

        service.updateState(WS, CONNECTION_ID, COLLECTION_ID, MirrorState.PAUSED);

        assertThat(row.getState()).isEqualTo(MirrorState.PAUSED);
        assertThat(row.getSyncStatus()).isEqualTo(SyncStatus.COMPLETE);
        verifyNoInteractions(syncRuns);
    }

    /** The job reads the collection in its own transaction, so it must not start before the resume is committed. */
    @Test
    void shouldAskForASyncOnlyAfterTheResumeIsCommitted() {
        OutlineCollectionAdminService service = service();
        OutlineCollection row = registeredRow(MirrorState.PAUSED, SyncStatus.COMPLETE);
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(row));
        doAnswer(call -> {
                    assertThat(inTransaction).isFalse();
                    return null;
                })
                .when(syncRuns)
                .sourceAdded(SOURCE);

        service.updateState(WS, CONNECTION_ID, COLLECTION_ID, MirrorState.ENABLED);

        assertThat(row.getState()).isEqualTo(MirrorState.ENABLED);
        assertThat(row.getSyncStatus()).isEqualTo(SyncStatus.PENDING);
        verify(syncRuns).sourceAdded(SOURCE);
    }

    @Test
    void updateState_sameState_isIdempotentNoSaveNoKick() {
        OutlineCollectionAdminService service = service();
        OutlineCollection row = registeredRow(MirrorState.PAUSED, SyncStatus.COMPLETE);
        when(collectionRepository.findLockedByWorkspaceIdAndConnectionIdAndCollectionId(
                        WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(row));

        service.updateState(WS, CONNECTION_ID, COLLECTION_ID, MirrorState.PAUSED);

        assertThat(row.getState()).isEqualTo(MirrorState.PAUSED);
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

        assertThatThrownBy(() -> service.updateState(WS, CONNECTION_ID, COLLECTION_ID, target))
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

        assertThatThrownBy(() -> service.updateState(WS, CONNECTION_ID, COLLECTION_ID, MirrorState.PAUSED))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void delete_erasesTheCollectionsDocuments_andTheRegistryRow() {
        OutlineCollectionAdminService service = service();
        OutlineCollection row = registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE);
        when(collectionRepository.lockForRemoval(WS, CONNECTION_ID, COLLECTION_ID))
                .thenReturn(Optional.of(7L));
        when(collectionRepository.findByWorkspaceIdAndId(WS, 7L)).thenReturn(Optional.of(row));

        // The admin saw an earlier registration, so the one that was made since stays.
        assertThatThrownBy(() -> service.delete(WS, CONNECTION_ID, COLLECTION_ID, "40"))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(documentErasure);

        service.delete(WS, CONNECTION_ID, COLLECTION_ID, "41");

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

    /** The picker asks under the bounded interactive page budget, not under the cap of a sync. */
    @Test
    void shouldOfferByNameWhatTheConnectionDoesNotIncludeWithinTheInteractiveBudget() {
        OutlineCollectionAdminService service = service();
        when(collectionRepository.findByWorkspaceIdAndConnectionId(WS, CONNECTION_ID))
                .thenReturn(List.of(registeredRow(MirrorState.ENABLED, SyncStatus.COMPLETE)));
        stubCandidateCollections(
                OutlineClientModels.collection(COLLECTION_ID, "Design", "col1", null, null, null),
                OutlineClientModels.collection("col-3", "research", "col3", null, null, null),
                OutlineClientModels.collection("col-2", "Archive", "col2", null, null, null));

        assertThat(service.listAvailable(WS, CONNECTION_ID))
                .extracting(AvailableCollectionDTO::nativeId)
                .containsExactly("col-2", "col-3");
        verify(outlineApiClient, never()).listCollections(anyString(), anyString(), eq(Person.REGISTRATION));
    }
}
