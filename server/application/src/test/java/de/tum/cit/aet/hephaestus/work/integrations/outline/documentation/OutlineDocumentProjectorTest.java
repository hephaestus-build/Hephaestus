package de.tum.cit.aet.hephaestus.work.integrations.outline.documentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlineIdentityResolver;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlineDocumentProjectorTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;
    private static final String SERVER_URL = "https://wiki.example.com";
    private static final String TEAM_ID = "9ff8ee7d-team";

    @Mock
    private OutlineDocumentRepository documentRepository;

    @Mock
    private OutlineCollectionRepository collectionRepository;

    @Mock
    private Outline sources;

    @Mock
    private OutlineIdentityResolver identityResolver;

    @Mock
    private OutlineDocumentPermission permission;

    @Mock
    private PersonDataCopyRecorder personCopies;

    private OutlineDocumentProjector projector;

    @BeforeEach
    void setUp() {
        projector = new OutlineDocumentProjector(
                documentRepository, collectionRepository, sources, identityResolver, personCopies, permission);
    }

    private static Server activeConnection() {
        return OutlineClientFixture.server(7L, WORKSPACE_ID, true, SERVER_URL, SERVER_URL, TEAM_ID);
    }

    private void selected(OutlineDocument document) {
        var connection = activeConnection();
        when(permission.permits(WORKSPACE_ID, 11L)).thenReturn(true);
        when(sources.active(WORKSPACE_ID)).thenReturn(List.of(connection));
        when(documentRepository.findByWorkspaceIdAndIdForProjection(WORKSPACE_ID, connection, 11L))
                .thenReturn(Optional.of(document));
    }

    @Test
    void readsOneDocumentAndRecordsAllDistinctWritersIncludingCollaborators() {
        var document = new OutlineDocument();
        document.setId(11L);
        document.setWorkspaceId(WORKSPACE_ID);
        document.setConnectionId(7L);
        document.setDocumentId("native");
        document.setCollectionId("collection");
        document.setCreatedBySubject("author");
        document.setCreatedByName("Ada");
        document.setUpdatedBySubject("author");
        document.setCollaboratorSubjects(List.of("author", "editor"));
        document.setBodyMarkdown("Design notes");
        document.setArchivedAt(Instant.parse("2026-02-01T00:00:00Z"));
        selected(document);
        var collection = new OutlineCollection();
        collection.setName("Decisions");
        when(collectionRepository.findByWorkspaceIdAndConnectionIdAndCollectionId(WORKSPACE_ID, 7L, "collection"))
                .thenReturn(Optional.of(collection));
        when(identityResolver.resolveAccountId(WORKSPACE_ID, SERVER_URL, TEAM_ID, "author"))
                .thenReturn(Optional.of(555L));

        var projected = projector.documentById(WORKSPACE_ID, 11L).orElseThrow();

        assertThat(projected.mirrorId()).isEqualTo(11L);
        assertThat(projected.documentId()).isEqualTo("native");
        assertThat(projected.bodyMarkdown()).isEqualTo("Design notes");
        assertThat(projected.createdByName()).isEqualTo("Ada");
        assertThat(projected.createdByAccountId()).isEqualTo(555L);
        assertThat(projected.updatedByAccountId()).isEqualTo(555L);
        assertThat(projected.collectionName()).isEqualTo("Decisions");
        verify(identityResolver).resolveAccountId(WORKSPACE_ID, SERVER_URL, TEAM_ID, "author");
        verify(personCopies).recordWriter(new PersonCopyIdentity("OUTLINE", SERVER_URL, "author", TEAM_ID));
        verify(personCopies).recordWriter(new PersonCopyIdentity("OUTLINE", SERVER_URL, "editor", TEAM_ID));
        verifyNoMoreInteractions(personCopies);
    }

    @Test
    void doesNotReadOrRecordWritersAfterAccessIsLost() {
        assertThat(projector.documentById(WORKSPACE_ID, 11L)).isEmpty();
        verifyNoInteractions(documentRepository, sources, identityResolver, personCopies, collectionRepository);
    }

    @Test
    void skipsDeletedDocumentsBeforeLookingUpAuthorsOrCollections() {
        var document = new OutlineDocument();
        document.setDeletedAt(Instant.parse("2026-02-01T00:00:00Z"));
        selected(document);
        assertThat(projector.documentById(WORKSPACE_ID, 11L)).isEmpty();
        verifyNoInteractions(identityResolver, personCopies, collectionRepository);
    }
}
