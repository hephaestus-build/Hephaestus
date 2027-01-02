package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

@Import(FigmaFileIntegrationTest.RecordedFigma.class)
class FigJamWorkApiIntegrationTest extends ToolWorkContract {
    @Autowired
    private BoardStorageData boards;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WebTestClient http;

    @Autowired
    private FigmaFileIntegrationTest.RecordedFigma figma;

    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    protected List<Type> types() {
        return List.of(new Type("figma.board", "/work/figma/boards", false));
    }

    @Override
    protected @Nullable Noun noun() {
        return null;
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }

    /** Figma names who saved a version, so the frame is by that person. */
    @Override
    protected Said said() {
        var work = prepare();
        long workspace = workspaceId(work);
        var app = UUID.fromString(post(
                        work,
                        "/integration-apps",
                        Map.of(
                                "kind", "FIGMA",
                                "serverUrl", "https://www.figma.com",
                                "clientId", "client",
                                "clientSecret", UUID.randomUUID().toString()))
                .path("id")
                .asString());
        var opening = new Connection(workspace, IntegrationKind.FIGMA, new FigmaConfig(app, "writer", false, null));
        opening.setCredentials(
                new OAuthToken(app, "access", "refresh", Instant.now().plusSeconds(3600)), converter);
        fixtureSql.first().bind().run(() -> lifecycle.bindApp(opening));
        var connection = fixtureSql
                .first()
                .bind()
                .call(() -> ConnectionFixtures.connect(lifecycle, connections.saveAndFlush(opening)));
        post(
                work,
                "/connections/" + connection.getId() + "/figma/selections",
                Map.of("scope", "file:abc123", "workspaceVisible", true));
        fixtureSql.write(rows -> {
            var identity = new Identity();
            identity.setAccount(accountRepository.getReferenceById(work.stranger()));
            identity.setServerId(Objects.requireNonNull(connection.getServerId()));
            identity.setProviderUserKey("writer");
            identities.saveAndFlush(identity);
        });
        var item = OrganizationJobs.workspace(workspace)
                .call(() -> fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject(
                        "SELECT item_id::text FROM figma.file WHERE workspace_id = ? AND connection_id = ?",
                        String.class,
                        workspace,
                        connection.getId()))));
        return new Said(
                work, connection.getId(), Address.item(FigmaSync.KIND, item).part(PartType.NODE, "6:7"), "Pay");
    }

    /** The recorded file has comments once one was posted. Other tests count what they post. */
    @Override
    protected Whole whole() {
        var said = said();
        figma.posted.set(1);
        long workspace = workspaceId(said.work());
        OrganizationJobs.workspace(workspace)
                .run(() -> fixtureSql.write(rows -> rows.update(
                        "UPDATE figma.file SET version_author_subject = 'writer' WHERE workspace_id = ? AND connection_id = ?",
                        workspace,
                        said.connection())));
        return new Whole(
                said.work(),
                said.connection(),
                List.of(Address.item(said.part().kind(), said.part().item())));
    }

    @AfterEach
    void forgetComments() {
        figma.posted.set(0);
    }

    private JsonNode post(Work work, String path, Map<String, ?> body) {
        return Objects.requireNonNull(http.post()
                .uri("/workspaces/" + work.workspace() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + work.reader()))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    @Override
    protected Work prepare() {
        var sender = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("figma-contract", "Contract", "figma-contract", AccountType.ORG, sender);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        // A member can send a board only while the workspace takes board reviews and they allow AI for their work.
        boards.takesBoardReviews(workspace, true);
        jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", workspace.getId());
        jdbc.update(
                "UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id IN (?, ?)",
                accountId(sender),
                accountId(other));
        long board = BoardRows.board(workspace.getId());
        long item = boards.item(workspace, board);
        boards.version(workspace, board, accountId(sender));
        return new Work(
                "figma-contract", accountId(sender), accountId(other), Map.of("figma.board", Long.toString(item)));
    }
}
