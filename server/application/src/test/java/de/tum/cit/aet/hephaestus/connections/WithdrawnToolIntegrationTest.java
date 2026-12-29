package de.tum.cit.aet.hephaestus.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.provider.quillroom.QuillroomDocuments;
import de.tum.cit.aet.hephaestus.work.provider.quillroom.QuillroomStore;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * The tool of {@link SixthToolIntegrationTest} after its adapter is gone: connecting and receiving end, but a connection
 * that is still stored can be read and ended, because its settings stay. A database restore can bring one back at any
 * time.
 */
@Import({TestTool.Stored.class, QuillroomConnection.Stored.class, QuillroomStore.class})
class WithdrawnToolIntegrationTest extends BaseIntegrationTest {
    private static final IntegrationKind TOOL = TestTool.KIND;

    @Autowired
    private WebhookController webhooks;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private RestoredDisconnects restored;

    @Autowired
    private QuillroomStore documents;

    @Autowired
    private WorkspaceRepository workspaces;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    /** The database is shared, and a server without this tool cannot read the settings of a connection of it. */
    @AfterEach
    void removeTheConnectionsOfTheTool() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldHaveNoAddressAndNoStrategyForAWithdrawnTool() throws Exception {
        assertThat(strategies.find(TOOL)).isEmpty();
        MockMvcBuilders.standaloneSetup(webhooks)
                .build()
                .perform(post("/webhooks/figma").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldReadAndDisconnectAStoredConnectionOfAWithdrawnTool() {
        var stored = store();

        lifecycle.disconnect(
                stored,
                Cause.byAccount("DISCONNECT", "ADMIN", null, "withdrawn-disconnect", null),
                strategies.find(TOOL).orElse(null));

        assertThat(state(stored)).isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldRollBackRecoveryWhenTheWithdrawnToolHasNoErasureOwner() {
        var stored = store();
        long workspaceId = stored.getWorkspaceId();
        long id = Objects.requireNonNull(stored.getId());

        assertThatThrownBy(() -> restored.disconnectAgain(workspaceId, id))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("owner of its DERIVED rows");
        assertThat(state(stored)).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldReadAndEraseTheRestoredDocumentWithoutAnAccountProviderOrInstalledAdapter() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("quillroom"));
        var settings = new QuillroomConnection.Settings(QuillroomConnection.SERVER, "team");
        var connection = new Connection(Objects.requireNonNull(workspace.getId()), QuillroomConnection.KIND, settings);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var id = connections.saveAndFlush(connection).getId();

        var stored = connections.findById(id).orElseThrow();
        assertThat(stored.getKind()).isEqualTo(QuillroomConnection.KIND);
        assertThat(stored.getConfig()).isEqualTo(settings);
        assertThat(stored.getOrigin()).isEqualTo(QuillroomConnection.SERVER);
        assertThat(stored.getConfig().sourceNamespace(stored.getKind())).isEmpty();
        assertThat(strategies.find(stored.getKind())).isEmpty();
        var item = new ItemRef(
                stored.getWorkspaceId(),
                42L,
                DocumentEvents.DOCUMENT,
                19L,
                null,
                null,
                id,
                stored.getKind().name());
        documents.select(item);
        var authors = Set.of(new PersonIdentity(9L, "ari", null));
        var steps = mock(EventSteps.class);
        when(steps.claimEvent()).thenReturn(true);
        var event = new Event(
                "quillroom",
                "document",
                stored.getWorkspaceId(),
                Instant.EPOCH,
                """
                {"title":"Plan","body":"Restored text"}
                """,
                new QuillroomDocuments.Delivery(item));
        assertThat(new QuillroomDocuments(documents).handle(event, steps)).isInstanceOf(EventHandler.Answer.Done.class);
        documents.attest(item, authors);
        assertThat(documents.read(item)).isPresent();

        assertThat(restored.disconnectAgain(stored.getWorkspaceId(), id)).isTrue();
        assertThat(state(stored)).isEqualTo(ConnectionState.DISCONNECTED);
        documents.select(item);
        documents.attest(item, authors);
        assertThat(documents.read(item)).isEmpty();
        documents.deselect(item);
        assertThat(restored.disconnectAgain(stored.getWorkspaceId(), id)).isFalse();
    }

    private Connection store() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("withdrawn"));
        var connection = new Connection(Objects.requireNonNull(workspace.getId()), TOOL, new TestTool.Settings(null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private ConnectionState state(Connection connection) {
        return connections
                .findById(Objects.requireNonNull(connection.getId()))
                .orElseThrow()
                .getState();
    }
}
