package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import static org.mockito.Mockito.inOrder;

import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlinePurgeContributorTest extends BaseUnitTest {

    @Mock
    private OutlineDocumentRepository outlineDocumentRepository;

    @Mock
    private OutlineCollectionRepository outlineCollectionRepository;

    @Mock
    private OutlineMembershipRepository memberships;

    private OutlinePurgeContributor adapter() {
        return new OutlinePurgeContributor(outlineDocumentRepository, outlineCollectionRepository, memberships);
    }

    /** The registrations are locked before the documents, as a mirror write shares one before its document. */
    @Test
    void deleteWorkspaceData_erasesAllLocalOutlineData() {
        adapter().deleteWorkspaceData(789L);

        var order = inOrder(outlineCollectionRepository, outlineDocumentRepository, memberships);
        order.verify(outlineCollectionRepository).lockWorkspaceForRemoval(789L);
        order.verify(memberships).deleteWorkspace(789L);
        order.verify(outlineDocumentRepository).deleteByWorkspaceId(789L);
        order.verify(outlineCollectionRepository).deleteByWorkspaceId(789L);
    }
}
