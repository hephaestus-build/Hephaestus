package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A team project's name must read as what it is: the route refuses one that hides characters or shows nothing. */
class TeamProjectNameIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @ParameterizedTest
    @ValueSource(strings = {"Cups\u202E", "\u2066Cups\u2069", "Cu\u200Bps", "\u3164Cups", "\u2800"})
    void shouldRefuseANameThatHidesCharactersOrShowsNothingAndStoreNoTeam(String name) {
        TeamProjectRows rows = new TeamProjectRows(jdbc);
        Workspace workspace = WorkspaceTestFixtures.activeWorkspace(
                "names-" + UUID.randomUUID().toString().substring(0, 8));
        workspace.setPublicActivityEnabled(false);
        Workspace saved = workspaces.save(workspace);
        long id = Objects.requireNonNull(saved.getId());
        rows.teamMentoring(id, true);
        long admin = Objects.requireNonNull(persistAccount("Ada Admin").getId());
        workspaceMembershipService.createMembership(saved, admin, WorkspaceRole.ADMIN);

        client.post()
                .uri("/workspaces/{slug}/admin/team-projects", saved.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(Map.of("name", name, "requestKey", UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(rows.teams(id)).isZero();
    }
}
