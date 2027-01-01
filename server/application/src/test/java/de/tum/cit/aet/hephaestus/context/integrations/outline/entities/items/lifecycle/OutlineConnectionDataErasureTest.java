package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class OutlineConnectionDataErasureTest extends BaseUnitTest {
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 5L, "team-9", 7L);

    @Mock
    private OutlineDocumentErasure documents;

    @Mock
    private OutlineCollectionRepository collections;

    @Mock
    private ConversationContextLocks context;

    @Mock
    private OutlineMembershipRepository memberships;

    @InjectMocks
    private OutlineConnectionDataErasure erasure;

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldCoverOnlyOutline(IntegrationKind kind) {
        assertThat(erasure.covers(kind)).isEqualTo(IntegrationKind.OUTLINE.equals(kind));
    }

    /** A mirror write shares a registration before it writes a document. */
    @Test
    void shouldHoldTheRegistrationsBeforeTheDocumentsAndEraseNothingYet() {
        erasure.hold(REF);

        var order = inOrder(collections, documents);
        order.verify(collections).findLockedByWorkspaceIdAndConnectionIdOrderByIdAsc(5L, 7L);
        order.verify(documents).lockConnection(5L, 7L);
        verifyNoMoreInteractions(collections, documents);
        verifyNoInteractions(context, memberships);
    }

    @Test
    void shouldEraseTheDocumentsAndTheRegistrationsUnderTheContextFence() {
        erasure.erase(REF);

        var order = inOrder(context, memberships, documents, collections);
        order.verify(context).requireExcluded(5L);
        order.verify(memberships).deleteConnection(5L, 7L);
        order.verify(documents).eraseConnection(5L, 7L);
        order.verify(collections).deleteByWorkspaceIdAndConnectionId(5L, 7L);
    }

    @Test
    void shouldEraseNothingWithoutTheContextFence() {
        doThrow(new IllegalStateException("no fence")).when(context).requireExcluded(5L);

        assertThatThrownBy(() -> erasure.erase(REF)).hasMessage("no fence");

        verify(context).requireExcluded(5L);
        verifyNoInteractions(memberships, documents, collections);
    }
}
