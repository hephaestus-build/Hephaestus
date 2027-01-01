package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Erasure integration tests (Testcontainers) for the Outline workspace-purge arm: purging one workspace drops
 * every mirrored document for it and leaves another workspace's documents untouched — completeness and no
 * over-reach. Distinct workspace ids per test give isolation without a clean-between step.
 */
class OutlinePurgeContributorIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlinePurgeContributor contributor;

    @Autowired
    private OutlineDocumentRepository repository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private OutlineDocument document(long workspaceId, long connectionId, String documentId) {
        OutlineDocument doc = new OutlineDocument();
        doc.setWorkspaceId(workspaceId);
        doc.setConnectionId(connectionId);
        doc.setDocumentId(documentId);
        doc.setItemId(WorkFixtures.supply(
                        doc.getWorkspaceId(), doc.getConnectionId(), DocumentEvents.DOCUMENT, doc.getDocumentId(), null)
                .itemId());
        doc.setCollectionId("col-1");
        doc.setTitle("Design decision");
        doc.setSlug("design-decision");
        doc.setBodyMarkdown("# Why\n\nWe chose X over Y.");
        return doc;
    }

    @Test
    void purge_erasesTheWorkspacesDocumentsAndSparesAnother() {
        var first = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("purge-a-" + UUID.randomUUID()));
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("purge-b-" + UUID.randomUUID()));
        long wsA = first.getId();
        long wsB = second.getId();
        var sourceA = OutlineTestFixtures.connection(connections, first);
        var sourceB = OutlineTestFixtures.connection(connections, second);
        var a1 = databaseTestUtils.saveInWorkspace(wsA, repository, document(wsA, sourceA.getId(), "doc-a1"));
        var a2 = databaseTestUtils.saveInWorkspace(wsA, repository, document(wsA, sourceA.getId(), "doc-a2"));
        var b1 = databaseTestUtils.saveInWorkspace(wsB, repository, document(wsB, sourceB.getId(), "doc-b1"));

        // The production purge runs the contributor chain inside one transaction (WorkspacePurgeIntegrationTest →
        // workspaceLifecycleService.purgeWorkspace); mirror that boundary so the bulk delete has an active tx.
        OrganizationJobs.workspace(wsA)
                .run(() -> transactionTemplate.executeWithoutResult(status -> contributor.deleteWorkspaceData(wsA)));

        assertThat(stored(wsA, a1)).isEmpty();
        assertThat(stored(wsA, a2)).isEmpty();
        assertThat(stored(wsB, b1)).isPresent();
    }

    private Optional<OutlineDocument> stored(long workspace, OutlineDocument document) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> repository.findByWorkspaceIdAndId(workspace, document.getId()));
    }
}
