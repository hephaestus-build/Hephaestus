package de.tum.cit.aet.hephaestus.context.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.ai.usage.contract.PersonalReviews;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom.QuillroomDocuments;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom.QuillroomStore;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
    private ItemRepository items;

    @Autowired
    private SourceItems copies;

    @Autowired
    private PersonalReviews personalReviews;

    @Autowired
    private OutlineDocumentRepository mirrors;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private CheckRepository checks;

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
                .perform(post("/webhooks/sixth").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}"))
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
                .hasMessageContaining("needs exactly one owner of its SOURCE rows");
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
        long ws = stored.getWorkspaceId();
        var mirror = OutlineTestFixtures.document(mirrors, outline);
        long source = mirror.getId();
        var item = WorkFixtures.supply(ws, id, new ItemKind("quillroom.document"), mirror.getDocumentId(), null);
        var peerItem = WorkFixtures.supply(ws, outline.getId(), DocumentEvents.DOCUMENT, mirror.getDocumentId(), null);
        mirror.setItemId(peerItem.itemId());
        mirrors.saveAndFlush(mirror);
        assertThat(item.itemId()).isNotEqualTo(peerItem.itemId());
        assertThat(item.sourceTool()).isEqualTo(stored.getKind().name());
        var target = new ReviewIntegrationData.Scenario(
                workspace,
                scenario.account(),
                scenario.practice(),
                items.findByIdAndWorkspaceId(item.itemId(), ws).orElseThrow());
        var peer = new ReviewIntegrationData.Scenario(
                workspace,
                scenario.account(),
                scenario.practice(),
                items.findByIdAndWorkspaceId(peerItem.itemId(), ws).orElseThrow());
        var other = data.scenario();
        var otherConnection = OutlineTestFixtures.connection(connections, other.workspace());
        long otherWs = other.workspace().getId();
        var otherItem = WorkFixtures.supply(
                otherWs, otherConnection.getId(), DocumentEvents.DOCUMENT, mirror.getDocumentId(), null);
        var elsewhere = new ReviewIntegrationData.Scenario(
                other.workspace(),
                other.account(),
                other.practice(),
                items.findByIdAndWorkspaceId(otherItem.itemId(), otherWs).orElseThrow());
        var removed = data.check(target, CheckOutcome.NOT_MET, Instant.now()).getId();
        var check = data.check(peer, CheckOutcome.NOT_MET, Instant.now());
        var retained = check.getId();
        var isolated =
                data.check(elsewhere, CheckOutcome.NOT_MET, Instant.now()).getId();
        var child = WorkFixtures.supply(ws, outline.getId(), new ItemKind("outline.part"), "1", peerItem.itemId());
        WorkFixtures.supply(ws, id, new ItemKind("quillroom.part"), "1", item.itemId());
        var exported = new SourceItems.Match(ws, peer.item().getId(), true);
        var part = new SourceItems.Match(ws, child.itemId(), false);
        assertThat(personalReviews.reviewIds(null, List.of(), List.of(), List.of(source)))
                .containsExactly(check.getReviewId());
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
        assertThat(checks.findByIdAndWorkspaceId(removed, ws)).isEmpty();
        assertThat(checks.findByIdAndWorkspaceId(retained, ws)).isPresent();
        assertThat(checks.findByIdAndWorkspaceId(isolated, other.workspace().getId()))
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
