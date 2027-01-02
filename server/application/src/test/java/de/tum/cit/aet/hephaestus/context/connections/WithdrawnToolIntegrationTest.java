package de.tum.cit.aet.hephaestus.context.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * The tool of {@link SixthToolIntegrationTest} after its adapter is gone: connecting and receiving end, but a connection
 * that is still stored can be read and ended, because its settings stay. A database restore can bring one back at any
 * time. Only a tool of the product can store work, so Figma loses its adapter here for the test of a stored file.
 */
@Import({TestTool.Stored.class, WithdrawnToolIntegrationTest.WithoutFigma.class})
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
    private IntegrationCatalog tools;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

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
    void shouldReadAndEraseTheRestoredFileOfAToolWithoutItsAdapter() {
        var scenario = data.scenario();
        var workspace = scenario.workspace();
        var settings = new FigmaConfig(null, "writer", false, null);
        var connection = new Connection(Objects.requireNonNull(workspace.getId()), IntegrationKind.FIGMA, settings);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        var id = connections.saveAndFlush(connection).getId();

        var stored = connections.findById(id).orElseThrow();
        assertThat(stored.getKind()).isEqualTo(IntegrationKind.FIGMA);
        assertThat(stored.getConfig()).isEqualTo(settings);
        assertThat(tools.connectableKinds()).doesNotContain(stored.getKind());
        assertThat(strategies.find(stored.getKind())).isEmpty();
        var outline = OutlineTestFixtures.connection(connections, workspace);
        long ws = stored.getWorkspaceId();
        var mirror = OutlineTestFixtures.document(mirrors, outline);
        long source = mirror.getId();
        var item = WorkFixtures.supply(ws, id, new ItemKind("figma.file"), mirror.getDocumentId(), null);
        var peerItem = WorkFixtures.supply(ws, outline.getId(), DocumentEvents.DOCUMENT, mirror.getDocumentId(), null);
        mirror.setItemId(peerItem.itemId());
        OrganizationJobs.workspace(ws).run(() -> mirrors.saveAndFlush(mirror));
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
        WorkFixtures.supply(ws, id, new ItemKind("figma.part"), "1", item.itemId());
        var exported = new SourceItems.Match(ws, peer.item().getId(), true);
        var part = new SourceItems.Match(ws, child.itemId(), false);
        Set<UUID> reviews = OrganizationJobs.workspace(ws)
                .call(() -> fixtureSql.read(
                        jdbc -> personalReviews.reviewIds(null, List.of(), List.of(), List.of(source))));
        assertThat(reviews).containsExactly(check.getReviewId());
        assertThat(copiesOf(ws, source)).containsExactlyInAnyOrder(exported, part);
        select(item);
        assertThat(files(ws, id)).containsExactly(item.itemId());

        assertThat(restored.disconnectAgain(stored.getWorkspaceId(), id, Instant.now()))
                .isTrue();
        assertThat(state(stored)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(files(ws, id)).isEmpty();
        assertThat(items.findByIdAndWorkspaceId(peerItem.itemId(), ws)).isPresent();
        assertThat(restored.disconnectAgain(stored.getWorkspaceId(), id, Instant.now()))
                .isFalse();
        assertThat(checks.findByIdAndWorkspaceId(removed, ws)).isEmpty();
        assertThat(checks.findByIdAndWorkspaceId(retained, ws)).isPresent();
        assertThat(checks.findByIdAndWorkspaceId(isolated, other.workspace().getId()))
                .isPresent();
        assertThat(copiesOf(ws, source)).containsExactlyInAnyOrder(exported, part);
    }

    /** Row security shows a document only to its workspace or its person. */
    private List<SourceItems.Match> copiesOf(long workspaceId, long document) {
        return OrganizationJobs.workspace(workspaceId)
                .call(() -> fixtureSql.read(jdbc -> copies.find(List.of(), List.of(), List.of(document))));
    }

    /** The stored file, as its adapter wrote it before it was gone. */
    private void select(ItemRef item) {
        var selection = UUID.randomUUID();
        OrganizationJobs.workspace(item.workspaceId()).run(() -> {
            rows.update("""
                INSERT INTO figma.selection(workspace_id,connection_id,id,scope,workspace_visible,name,synced_at)
                VALUES (?,?,?,'file:abc123',true,'Plan',now())
                """, item.workspaceId(), item.connectionId(), selection);
            rows.update("""
                INSERT INTO figma.file(workspace_id,connection_id,item_id,selection_id,name,editor_type,version,
                                       reported_version,comments_checked_at,last_touched_at,revision)
                VALUES (?,?,?,?,'Plan','figma','41','41',now(),now(),1)
                """, item.workspaceId(), item.connectionId(), item.itemId(), selection);
        });
    }

    private List<Long> files(long workspaceId, long connectionId) {
        return OrganizationJobs.workspace(workspaceId)
                .call(() -> rows.queryForList(
                        "SELECT item_id FROM figma.file WHERE workspace_id=? AND connection_id=?",
                        Long.class,
                        workspaceId,
                        connectionId));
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

    /** What a version without the adapter does not have. The settings, the stored rows and their erasure stay. */
    @TestConfiguration
    static class WithoutFigma {
        @Bean
        static BeanDefinitionRegistryPostProcessor withdrawFigma() {
            return registry -> List.of("figmaTool", "figmaConnectionRequest", "figmaConnectionStrategy")
                    .forEach(registry::removeBeanDefinition);
        }
    }
}
