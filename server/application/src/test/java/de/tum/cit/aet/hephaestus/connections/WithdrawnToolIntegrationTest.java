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
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.agentruns.contract.PersonalReviews;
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
import de.tum.cit.aet.hephaestus.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomDocuments;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomStore;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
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

    @Autowired
    private ItemIndexService items;

    @Autowired
    private SourceItems copies;

    @Autowired
    private PersonalReviews personalReviews;

    @Autowired
    private OutlineDocumentRepository mirrors;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResultRepository results;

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

        assertThatThrownBy(() -> restored.disconnectAgain(workspaceId, id, Instant.now()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("owner of its DERIVED rows");
        assertThat(state(stored)).isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldReadAndEraseTheRestoredDocumentWithoutAnAccountProviderOrInstalledAdapter() {
        var scenario = data.scenario();
        var workspace = scenario.workspace();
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
        var outline = OutlineTestFixtures.connection(connections, workspace);
        long source = OutlineTestFixtures.document(mirrors, outline).getId();
        // Within a workspace, a document ID names one document of all tools.
        long withdrawn = source + 1;
        long ws = stored.getWorkspaceId();
        var target = data.onOtherWork(scenario, DocumentEvents.DOCUMENT, withdrawn, id);
        var peer = data.onOtherWork(scenario, DocumentEvents.DOCUMENT, source, outline.getId());
        var other = data.scenario();
        var elsewhere = data.onOtherWork(
                other,
                DocumentEvents.DOCUMENT,
                source,
                OutlineTestFixtures.connection(connections, other.workspace()).getId());
        var item = items.importRoot(new ItemRegistration(ws, DocumentEvents.DOCUMENT, withdrawn, null), id);
        assertThat(item.itemId()).isEqualTo(target.item().getId());
        assertThat(item.sourceTool()).isEqualTo(stored.getKind().name());
        var removed = data.result(target, ResultOutcome.NOT_MET, Instant.now()).getId();
        var result = data.result(peer, ResultOutcome.NOT_MET, Instant.now());
        var retained = result.getId();
        var isolated =
                data.result(elsewhere, ResultOutcome.NOT_MET, Instant.now()).getId();
        assertThat(items.workspacesWithSources(Set.of(DocumentEvents.DOCUMENT.value()), List.of(source)))
                .containsExactly(ws);
        var partKind = new ItemKind("test.part");
        var child =
                items.upsert(new ItemRegistration(ws, partKind, 1L, peer.item().getId()));
        items.upsert(new ItemRegistration(ws, partKind, 2L, item.itemId()));
        var exported = new SourceItems.Match(ws, peer.item().getId(), true);
        var part = new SourceItems.Match(ws, child.itemId(), false);
        assertThat(personalReviews.reviewIds(null, List.of(), List.of(), List.of(source)))
                .containsExactly(result.getReviewId());
        assertThat(items.idsOfSources(
                        ws, List.of(new ItemIndexService.Source(DocumentEvents.DOCUMENT.value(), source))))
                .isEmpty();
        assertThat(items.idsOfSources(
                        ws, List.of(new ItemIndexService.Source(DocumentEvents.DOCUMENT.value(), withdrawn, id))))
                .containsOnlyKeys(item.itemId());
        assertThat(copies.find(List.of(), List.of(), List.of(source))).containsExactlyInAnyOrder(exported, part);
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
                new QuillroomDocuments.Delivery(item),
                stored.getId());
        assertThat(new QuillroomDocuments(documents).handle(event, steps)).isInstanceOf(EventHandler.Answer.Done.class);
        documents.attest(item, authors);
        assertThat(documents.read(item)).isPresent();

        assertThat(restored.disconnectAgain(stored.getWorkspaceId(), id, Instant.now()))
                .isTrue();
        assertThat(state(stored)).isEqualTo(ConnectionState.DISCONNECTED);
        documents.select(item);
        documents.attest(item, authors);
        assertThat(documents.read(item)).isEmpty();
        documents.deselect(item);
        assertThat(restored.disconnectAgain(stored.getWorkspaceId(), id, Instant.now()))
                .isFalse();
        assertThat(results.findByIdAndWorkspaceId(removed, ws)).isEmpty();
        assertThat(results.findByIdAndWorkspaceId(retained, ws)).isPresent();
        assertThat(results.findByIdAndWorkspaceId(isolated, other.workspace().getId()))
                .isPresent();
        assertThat(copies.find(List.of(), List.of(), List.of(source))).containsExactlyInAnyOrder(exported, part);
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
