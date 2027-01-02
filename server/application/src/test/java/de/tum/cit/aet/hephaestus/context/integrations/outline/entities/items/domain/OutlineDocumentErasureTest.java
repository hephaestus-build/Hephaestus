package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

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

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure.Reason;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineDocumentAccess;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * While the connection stays, the other modules erase between the lock of the document rows and their deletion, and hear
 * why. When it ends, they erase before Work.
 */
@Tag("unit")
class OutlineDocumentErasureTest {
    private static final long WORKSPACE = 3;
    private static final long CONNECTION = 5;

    private static final WorkspaceConnectionRef SOURCE =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, null, CONNECTION);
    private final OutlineDocumentRepository documents = mock(OutlineDocumentRepository.class);
    private final ItemErasure module = mock(ItemErasure.class);
    private final OutlineActivityRepository activity = mock();
    private final ItemImports imports = mock();
    private final OutlineDocumentErasure erasure =
            new OutlineDocumentErasure(documents, List.of(module), activity, imports);

    @Test
    void shouldLetTheModulesEraseBetweenTheLockAndTheDeletionWhenACollectionGoes() {
        when(documents.lockIdsOfCollection(WORKSPACE, CONNECTION, "handbook")).thenReturn(List.of(7L, 8L));
        when(documents.itemIds(WORKSPACE, CONNECTION, new Long[] {7L, 8L})).thenReturn(List.of(17L, 18L));

        assertThat(erasure.eraseCollection(WORKSPACE, CONNECTION, "handbook")).isEqualTo(2);

        var order = inOrder(documents, module, imports);
        order.verify(documents).lockIdsOfCollection(WORKSPACE, CONNECTION, "handbook");
        order.verify(module).eraseDocuments(SOURCE, List.of(17L, 18L), Reason.REMOVED_HERE);
        order.verify(imports).withdraw(SOURCE, 17L);
        order.verify(imports).withdraw(SOURCE, 18L);
        order.verify(documents).deleteByIds(WORKSPACE, new Long[] {7L, 8L});
    }

    @Test
    void shouldDeleteTheLockedDocumentsAndAskNoModuleWhenTheConnectionEnded() {
        when(documents.lockIdsOfConnection(WORKSPACE, CONNECTION)).thenReturn(List.of(7L));
        when(documents.deleteByIds(WORKSPACE, new Long[] {7L})).thenReturn(1);

        assertThat(erasure.eraseConnection(WORKSPACE, CONNECTION)).isEqualTo(1);

        verify(documents).deleteByIds(WORKSPACE, new Long[] {7L});
        verifyNoInteractions(module);
    }

    @Test
    void shouldKeepTheRowOfADocumentThatOutlineDeleted() {
        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.captor();
        ArgumentCaptor<Reason> reason = ArgumentCaptor.captor();

        when(documents.findAccess(WORKSPACE, 7))
                .thenReturn(Optional.of(
                        new OutlineDocumentAccess(WORKSPACE, 7, CONNECTION, null, null, new String[0], null)));
        when(documents.itemIds(WORKSPACE, CONNECTION, new Long[] {7L})).thenReturn(List.of(17L));
        erasure.deletedInOutline(WORKSPACE, 7);
        var order = inOrder(documents, imports);
        order.verify(documents).detachDeleted(WORKSPACE, CONNECTION, new Long[] {7L});
        order.verify(imports).withdraw(SOURCE, 17L);

        verify(module).eraseDocuments(eq(SOURCE), ids.capture(), reason.capture());
        assertThat(ids.getValue()).containsExactly(17L);
        assertThat(reason.getValue()).isEqualTo(Reason.DELETED_AT_TOOL);
        verify(documents).findAccess(WORKSPACE, 7);
        verify(activity).withdraw(WORKSPACE, CONNECTION, List.of(7L));
    }

    @Test
    void shouldAskNoModuleWhenNoDocumentIsStored() {
        when(documents.lockIdsOfCollection(WORKSPACE, CONNECTION, "handbook")).thenReturn(List.of());

        assertThat(erasure.eraseCollection(WORKSPACE, CONNECTION, "handbook")).isZero();
        erasure.deletedInOutline(WORKSPACE, 7L);

        verifyNoInteractions(module);
        verify(documents, never()).deleteByIds(anyLong(), any());
    }
}
