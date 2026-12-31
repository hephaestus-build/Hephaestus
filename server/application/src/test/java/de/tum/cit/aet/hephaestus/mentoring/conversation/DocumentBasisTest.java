package de.tum.cit.aet.hephaestus.mentoring.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentoring.conversation.adapter.ConversationSourceErasure;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomDocuments;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomStore;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DocumentBasisTest {
    private final ItemIndexService items = mock();
    private final OutlineDocumentStates outline = mock();
    private final AnswerSourceRepository edges = mock();
    private final QuillroomStore store = new QuillroomStore();
    private final QuillroomDocuments reader = new QuillroomDocuments(store);
    private final ItemRef original = new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 101L, null, 22L, "QUILLROOM");
    private final WorkspaceConnectionRef source = new WorkspaceConnectionRef(QuillroomWork.KIND, 7L, null, 22L);

    @Test
    void shouldRefuseAStaleArchiveAndAnOpenTurnEvenIfAReplacementCanReadTheSameNumber() {
        deliver(original);
        var replacement = new ItemRef(7L, 43L, DocumentEvents.DOCUMENT, 101L, null, 23L, "QUILLROOM");
        deliver(replacement);
        var id = UUID.randomUUID();
        var basis = new ConversationBasis(edges, mock(), mock(), mock(), outline, items, List.of(reader));
        when(edges.findSourceIds(7L, id, "DOCUMENT_ITEM")).thenReturn(List.of(42L));
        var indexed = Map.of(42L, new ItemIndexService.IndexedItem(original, false, 22L, true));
        when(items.findAllIndexed(7L, List.of(42L))).thenReturn(indexed);
        when(items.findAllIndexed(7L, Set.of(42L))).thenReturn(indexed);
        assertThat(basis.lostSource(7L, 8L, id)).isFalse();
        store.erase(source);
        assertThat(store.read(replacement)).isPresent();
        assertThat(basis.lostSource(7L, 8L, id)).isTrue();
        assertThat(basis.bindSources(
                        7L,
                        UUID.randomUUID(),
                        List.of(new ConversationBasis.Source(SourceKind.DOCUMENT_ITEM, 42L, "reviews.json"))))
                .isFalse();
        verifyNoInteractions(outline);
    }

    @Test
    void shouldTakeBackMixedAnswersAndRevokeOpenReadersOnlyForTheSelectedImport() {
        var basis = mock(ConversationBasis.class);
        var redaction = mock(ConversationRedaction.class);
        var changes = mock(ConversationContextChanges.class);
        var fence = mock(ConversationContextFence.class);
        var erasure = new ConversationSourceErasure(items, outline, basis, redaction, changes, fence);
        var ids = List.of(42L);
        var entries = List.of(UUID.randomUUID(), UUID.randomUUID());
        when(items.documentImports(source, List.of(101L))).thenReturn(ids);
        when(basis.entriesThatReadSources(7L, SourceKind.DOCUMENT_ITEM, ids)).thenReturn(entries);
        when(basis.accountsStillReading(7L, SourceKind.DOCUMENT_ITEM, ids)).thenReturn(List.of(8L));
        when(redaction.redactWithReaders(entries)).thenReturn(Set.of(9L));
        erasure.eraseDocuments(source, List.of(101L), ItemErasure.Reason.TOO_OLD);
        verifyNoInteractions(basis, changes, redaction, fence);
        erasure.eraseDocuments(source, List.of(101L), ItemErasure.Reason.DELETED_AT_TOOL);
        verify(fence).exclude(List.of(7L));
        verify(basis).entriesThatReadSources(7L, SourceKind.DOCUMENT_ITEM, ids);
        verify(basis).accountsStillReading(7L, SourceKind.DOCUMENT_ITEM, ids);
        verify(redaction).redactWithReaders(entries);
        verify(changes).changed(7L, Set.of(8L, 9L));
        verifyNoMoreInteractions(basis, redaction, changes);
    }

    private void deliver(ItemRef item) {
        store.select(item);
        var steps = mock(EventSteps.class);
        when(steps.claimEvent()).thenReturn(true);
        reader.handle(
                new Event(
                        "quillroom",
                        "document",
                        7L,
                        Instant.EPOCH,
                        "{\"title\":\"Plan\",\"body\":\"Draft\"}",
                        new QuillroomDocuments.Delivery(item),
                        null),
                steps);
        store.attest(item, Set.of(new PersonIdentity(9L, "ari", null)));
    }
}
