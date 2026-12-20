package de.tum.cit.aet.hephaestus.work.outline.lifecycle;

import static org.mockito.Mockito.inOrder;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlineWorkspacePurgeAdapterTest extends BaseUnitTest {

    @Mock
    private OutlineDocumentRepository outlineDocumentRepository;

    @Mock
    private OutlineCollectionRepository outlineCollectionRepository;

    private OutlineWorkspacePurgeAdapter adapter() {
        return new OutlineWorkspacePurgeAdapter(outlineDocumentRepository, outlineCollectionRepository);
    }

    /** The registrations are locked before the documents, as a mirror write shares one before its document. */
    @Test
    void deleteWorkspaceData_erasesAllLocalOutlineData() {
        adapter().deleteWorkspaceData(789L);

        var order = inOrder(outlineCollectionRepository, outlineDocumentRepository);
        order.verify(outlineCollectionRepository).lockWorkspaceForRemoval(789L);
        order.verify(outlineDocumentRepository).deleteByWorkspaceId(789L);
        order.verify(outlineCollectionRepository).deleteByWorkspaceId(789L);
    }
}
