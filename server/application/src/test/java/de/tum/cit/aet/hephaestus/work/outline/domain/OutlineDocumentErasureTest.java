package de.tum.cit.aet.hephaestus.work.outline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure.Reason;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The other modules erase between the lock of the document rows and their deletion, and hear why. */
@Tag("unit")
class OutlineDocumentErasureTest {
    private static final long WORKSPACE = 3;
    private static final long CONNECTION = 5;

    private final OutlineDocumentRepository documents = mock(OutlineDocumentRepository.class);
    private final ItemErasure module = mock(ItemErasure.class);
    private final OutlineDocumentErasure erasure = new OutlineDocumentErasure(documents, List.of(module));

    @Test
    void shouldLetTheModulesEraseBetweenTheLockAndTheDeletionWhenACollectionGoes() {
        when(documents.lockIdsOfCollection(WORKSPACE, CONNECTION, "handbook")).thenReturn(List.of(7L, 8L));
        when(documents.deleteByIds(WORKSPACE, new Long[] {7L, 8L})).thenReturn(2);

        assertThat(erasure.eraseCollection(WORKSPACE, CONNECTION, "handbook")).isEqualTo(2);

        var order = inOrder(documents, module);
        order.verify(documents).lockIdsOfCollection(WORKSPACE, CONNECTION, "handbook");
        order.verify(module).erase(WORKSPACE, DocumentEvents.DOCUMENT, List.of(7L, 8L), Reason.REMOVED_HERE);
        order.verify(documents).deleteByIds(WORKSPACE, new Long[] {7L, 8L});
    }

    @Test
    void shouldLetTheModulesEraseBetweenTheLockAndTheDeletionWhenTheWorkspaceLosesItsDocuments() {
        when(documents.lockIdsOfWorkspace(WORKSPACE)).thenReturn(List.of(7L));
        when(documents.deleteByIds(WORKSPACE, new Long[] {7L})).thenReturn(1);

        assertThat(erasure.eraseWorkspace(WORKSPACE)).isEqualTo(1);

        var order = inOrder(documents, module);
        order.verify(documents).lockIdsOfWorkspace(WORKSPACE);
        order.verify(module).erase(WORKSPACE, DocumentEvents.DOCUMENT, List.of(7L), Reason.REMOVED_HERE);
        order.verify(documents).deleteByIds(WORKSPACE, new Long[] {7L});
    }

    @Test
    void shouldKeepTheRowOfADocumentThatOutlineDeleted() {
        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.captor();
        ArgumentCaptor<Reason> reason = ArgumentCaptor.captor();

        erasure.deletedInOutline(WORKSPACE, 7);

        verify(module).erase(eq(WORKSPACE), eq(DocumentEvents.DOCUMENT), ids.capture(), reason.capture());
        assertThat(ids.getValue()).containsExactly(7L);
        assertThat(reason.getValue()).isEqualTo(Reason.DELETED_AT_TOOL);
        verifyNoInteractions(documents);
    }

    @Test
    void shouldAskNoModuleWhenNoDocumentIsStored() {
        when(documents.lockIdsOfWorkspace(WORKSPACE)).thenReturn(List.of());

        assertThat(erasure.eraseWorkspace(WORKSPACE)).isZero();

        verifyNoInteractions(module);
        verify(documents, never()).deleteByIds(anyLong(), any());
    }
}
