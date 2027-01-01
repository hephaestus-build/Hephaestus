package de.tum.cit.aet.hephaestus.connections.integrations.outline.connection;

import static de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck.WORDS;
import static de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck.insert;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.DisconnectErasureCheck;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** What the admin reads before an Outline disconnect is what the disconnect does. */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineDisconnectEffectsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String TEAM = "team-effects";

    @Autowired
    private DisconnectErasureCheck check;

    @Autowired
    private OutlineConnectionStrategy strategy;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private OutlineDocumentRepository documents;

    @Test
    void shouldEraseExactlyWhatItDeclaresWhenAnAdminDisconnectsOutline() {
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("outline-effects"));
        long workspaceId = workspace.getId();
        long person = Objects.requireNonNull(persistAccount("Outline admin").getId());
        var outline = new Connection(
                workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example.test", TEAM));
        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        outline.setCredentials(new BearerToken("ol-effects", null), credentials);
        Connection connection = connections.saveAndFlush(outline);
        long connectionId = Objects.requireNonNull(connection.getId());

        String collection = UUID.randomUUID().toString();
        insert(
                "outline.collection",
                Map.of(
                        "id",
                        880_201L,
                        "workspace_id",
                        workspaceId,
                        "connection_id",
                        connectionId,
                        "collection_id",
                        collection,
                        "state",
                        "ENABLED",
                        "sync_status",
                        "COMPLETE"));
        var document = new OutlineDocument();
        document.setWorkspaceId(workspaceId);
        document.setConnectionId(connectionId);
        document.setDocumentId(UUID.randomUUID().toString());
        document.setItemId(WorkFixtures.supply(
                        document.getWorkspaceId(),
                        document.getConnectionId(),
                        DocumentEvents.DOCUMENT,
                        document.getDocumentId(),
                        null)
                .itemId());
        document.setCollectionId(collection);
        document.setTitle("Handbook");
        document.setBodyMarkdown(WORDS);
        long documentId = Objects.requireNonNull(databaseTestUtils
                .saveInWorkspace(workspaceId, documents, document)
                .getId());
        check.seedReview(workspace, person, DocumentEvents.DOCUMENT.value(), documentId, connectionId);
        check.seedSync(workspaceId, connectionId, IntegrationKind.OUTLINE);

        var tables = DisconnectErasureCheck.derivedTables();
        tables.put(Erased.DOCUMENTS, Set.of("outline.document"));
        tables.put(Erased.COLLECTIONS, Set.of("outline.collection"));

        var kept = DisconnectErasureCheck.keptEverywhere();
        kept.put(Kept.OTHER_CHECKS, check.seedOtherReview(workspace, person, "scm.pull_request"));

        check.verify(connection, strategy, false, person, tables, kept);
    }
}
