package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementDTO;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The reads of {@link OperatorStatementReadIntegrationTest} on an instance that never stored a setting (#4958). */
class OperatorStatementUnsetIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldAnswerNothingSetWithoutCreatingTheSettingsRow() {
        long memberId = Objects.requireNonNull(persistAccount("Member").getId());
        Workspace workspace =
                workspaces.save(WorkspaceTestFixtures.activeWorkspace(Unique.name("without-own-resources")));
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                workspace.getId(),
                memberId);
        long outsiderId = Objects.requireNonNull(persistAccount("Outsider").getId());

        assertThat(read(outsiderId, "/operator", OperatorStatementDTO.class))
                .isEqualTo(new OperatorStatementDTO(null, null, false, null));
        assertThat(read(
                        memberId,
                        "/workspaces/" + workspace.getWorkspaceSlug() + "/support-resources",
                        SupportResourcesDTO.class))
                .isEqualTo(new SupportResourcesDTO(null, null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM instance_settings", Long.class))
                .isZero();
    }

    private <T> T read(long accountId, String uri, Class<T> type) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }
}
