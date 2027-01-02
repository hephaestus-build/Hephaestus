package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineOperationsTest {
    private final Outline sources = mock();
    private final OutlineReaders viewers = mock();
    private final OutlineDocumentRepository documents = mock();
    private final OutlineCollectionRepository collections = mock();
    private final OutlineDocumentPermission permission = mock();
    private final AccountIdentityQuery identities = mock();
    private final OutlineOperations operations =
            new OutlineOperations(sources, viewers, documents, collections, permission, identities);

    @Test
    void shouldProveThePinnedReaderAndRevisionWithoutLoadingTheBodyAndRefuseAnExpiredGrant() {
        var access = new Access(7, 5, "review", "review", 1, "PERSONAL");
        var item = new ItemRef(7, 41, DocumentEvents.DOCUMENT, 21L);
        var source = new Outline.Server(
                new Connection(7, 21, "outline", "team"),
                true,
                "https://wiki.example.com",
                "https://wiki.example.com",
                null,
                31L);
        var now = Instant.parse("2026-12-29T05:00:00Z");
        var viewer =
                new OutlineReaders.Reader(List.of("reader"), List.of(1L), now.minus(OutlineReaders.MAX_AGE), now, 3, 4);
        var selection = new OutlineCollection();
        selection.setId(11L);
        selection.setCollectionId("handbook");
        selection.recordAccess(selection.selection(), now, "read");
        selection.confirmAccess(selection.selection(), 3, 4);
        var doc = new OutlineDocument();
        doc.setId(19L);
        doc.setDocumentId("native");
        doc.setCollectionId("handbook");
        doc.setContentHash("hash");
        doc.setPublishedAt(now);
        doc.setVersion(2L);
        doc.setOutlineRevision(4L);
        doc.setBodyMarkdown("First line");
        doc.setCreatedBySubject("writer");
        var snapshot = OutlineDocumentSnapshot.of(doc);
        var version = snapshot.itemVersion("hash");
        when(documents.mirrorId(item)).thenReturn(19L);
        when(sources.recorded(7, 21)).thenReturn(Optional.of(source));
        when(viewers.viewer(7, 5, source)).thenReturn(Optional.of(viewer));
        when(documents.readableIds(7, source, viewer, List.of(19L))).thenReturn(List.of(19L));
        var verified = now.minusSeconds(30);
        when(documents.documentAccess(7, source, viewer, 19, true))
                .thenReturn(Optional.of(new OutlineDocumentRepository.DocumentAccess(
                        "native", "handbook", 4, 2, "reader", 1, verified)));
        when(documents.snapshot(7, 21, 19)).thenReturn(Optional.of(snapshot));
        when(viewers.permitted(source, List.of(19L))).thenReturn(Set.of(19L));
        when(permission.identities(7, 19)).thenReturn(List.of(new PersonIdentity(1, "writer", "team")));
        when(identities.resolveActiveAccountIds(1L, List.of("writer"), "team")).thenReturn(Map.of("writer", 6L));
        when(collections.findByWorkspaceIdAndConnectionIdAndCollectionId(7L, 21L, "handbook"))
                .thenReturn(Optional.of(selection));
        var proof = operations.authorize(access, item, version.value()).orElseThrow();
        assertThat(proof.accounts()).containsExactly(5L, 6L);
        assertThat(proof.dependencies()).contains(SourceDependencies.writer(new PersonIdentity(1, "writer", "team")));
        assertThat(proof.expiresAt()).isEqualTo(verified.plus(OutlineReaders.MAX_AGE));
        assertThat(operations.authorize(access, item, "earlier")).isEmpty();
        assertThat(operations.authorize(new Access(7, 5, "review", "review", 1, "WORKSPACE"), item, version.value()))
                .isEmpty();
        assertThat(operations.authorize(new Access(7, 5, "case", "case", 1, "OPERATIONAL"), item, version.value()))
                .contains(proof);
        assertThat(operations.authorize(new Access(7, 5, "run", "trial", 1, "OPERATIONAL"), item, version.value()))
                .contains(proof);
        var saved = new Access(7, 5, "case", "case", 1, "OPERATIONAL");
        var standing = operations.standing(saved, item).orElseThrow();
        assertThat(standing.expiresAt()).isEqualTo(proof.expiresAt());
        assertThat(operations.authorize(new Access(7, 5, "case", "case", 1, "PERSONAL"), item, version.value()))
                .isEmpty();
        verify(documents, never()).forReader(7, source, viewer, 19);
        var pinned = mock(ItemSnapshot.class);
        when(pinned.item()).thenReturn(item);
        when(pinned.version()).thenReturn(version);
        when(documents.forReader(7, source, viewer, 19)).thenReturn(Optional.of(doc));
        var body = operations.read(access, pinned).getFirst().entries().getFirst();
        assertThat(body.path()).isEqualTo("item/document.md");
        assertThat(body.side()).isNull();
        assertThat(body.text()).isEqualTo("First line");
        assertThat(body.writers()).containsExactly(new PersonIdentity(1, "writer", "team"));
        when(permission.identities(7, 19))
                .thenReturn(List.of(new PersonIdentity(1, "writer", "team"), new PersonIdentity(1, "peer", "team")));
        when(identities.resolveActiveAccountIds(1L, List.of("writer", "peer"), "team"))
                .thenReturn(Map.of("writer", 6L));
        assertThat(operations.authorize(access, item, version.value())).isEmpty();
        when(permission.identities(7, 19)).thenReturn(List.of(new PersonIdentity(1, "writer", "team")));
        doc.setOutlineRevision(5L);
        assertThat(operations.read(access, pinned)).isEmpty();
        when(documents.snapshot(7, 21, 19)).thenReturn(Optional.of(OutlineDocumentSnapshot.of(doc)));
        assertThat(operations.authorize(saved, item, version.value())).isEmpty();
        assertThat(operations.standing(saved, item)).contains(standing);
        when(documents.snapshot(7, 21, 19)).thenReturn(Optional.of(snapshot));
        selection.revokeAccess();
        selection.recordAccess(selection.selection(), now, "read");
        selection.confirmAccess(selection.selection(), 3, 5);
        assertThat(operations.authorize(access, item, version.value())).isEmpty();
        assertThat(operations.standing(saved, item)).isEmpty();
        selection.revokeAccess();
        selection.recordAccess(selection.selection(), viewer.since(), "read");
        selection.confirmAccess(selection.selection(), 3, 4);
        assertThat(operations.authorize(access, item, version.value())).isEmpty();
    }
}
