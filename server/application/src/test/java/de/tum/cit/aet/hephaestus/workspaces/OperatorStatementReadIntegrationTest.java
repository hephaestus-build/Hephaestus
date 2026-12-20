package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementDTO;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Who reads who runs the server and its support resources, and which text applies in a workspace (#4958). */
class OperatorStatementReadIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String INSTANCE_TEXT = "Talk to the student counselling service: https://example.org/help";
    private static final String WORKSPACE_TEXT = "Ask the team's trusted contact: https://example.org/team";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private JdbcTemplate jdbc;

    private long memberId;
    private Workspace own;
    private Workspace other;

    @BeforeEach
    void twoWorkspaces() {
        memberId = Objects.requireNonNull(persistAccount("Member of both").getId());
        own = workspaces.save(WorkspaceTestFixtures.activeWorkspace("with-own-resources"));
        other = workspaces.save(WorkspaceTestFixtures.activeWorkspace("without-own-resources"));
        for (Workspace workspace : new Workspace[] {own, other}) {
            jdbc.update(
                    "INSERT INTO membership (workspace_id, account_id, role) VALUES (?, ?, 'MEMBER')",
                    workspace.getId(),
                    memberId);
        }
    }

    @Test
    void shouldRefuseAnonymousReads() {
        for (String uri : new String[] {"/operator", resourcesOf(own.getWorkspaceSlug())}) {
            webTestClient
                    .get()
                    .uri(uri)
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody(Void.class);
        }
    }

    @Test
    void shouldAnswerNothingSetWithoutCreatingTheSettingsRow() {
        assertThat(operator(accountWithoutWorkspace())).isEqualTo(new OperatorStatementDTO(null, null, false, null));
        assertThat(resources(own.getWorkspaceSlug(), member(memberId))).isEqualTo(new SupportResourcesDTO(null, null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM instance_settings", Long.class))
                .isZero();
    }

    @Test
    void shouldShowTheOperatorStatementToAPersonWithoutAWorkspace() {
        setInstanceStatement();

        assertThat(operator(accountWithoutWorkspace()))
                .isEqualTo(new OperatorStatementDTO(
                        "Example University", "https://example.org/operator", true, INSTANCE_TEXT));
        webTestClient
                .get()
                .uri("/operator")
                .headers(headers -> headers.setBearerAuth(accountWithoutWorkspace()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.silentModeEngaged")
                .doesNotExist()
                .jsonPath("$.length()")
                .isEqualTo(4);
    }

    @Test
    void shouldReplaceTheInstanceTextOnlyInTheWorkspaceThatSetItsOwn() {
        setInstanceStatement();
        setWorkspaceText(own);

        assertThat(resources(own.getWorkspaceSlug(), member(memberId)))
                .isEqualTo(new SupportResourcesDTO(WORKSPACE_TEXT, SupportResourcesDTO.Source.WORKSPACE));
        assertThat(resources(other.getWorkspaceSlug(), member(memberId)))
                .isEqualTo(new SupportResourcesDTO(INSTANCE_TEXT, SupportResourcesDTO.Source.INSTANCE));
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void shouldAnswerAnOutsiderAsForAMissingWorkspace(boolean publicActivity) {
        setWorkspaceText(own);
        jdbc.update("UPDATE workspace SET public_activity_enabled = ? WHERE id = ?", publicActivity, own.getId());

        expectNotFound(own.getWorkspaceSlug(), accountWithoutWorkspace());
    }

    @Test
    void shouldLetAnInstanceAdminReadWithoutMembership() {
        setWorkspaceText(own);
        long adminId =
                Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());

        assertThat(resources(own.getWorkspaceSlug(), "mock-jwt-sub-" + adminId).text())
                .isEqualTo(WORKSPACE_TEXT);
    }

    @Test
    void shouldAnswerAMemberOfASuspendedWorkspaceAsForAMissingOne() {
        setWorkspaceText(own);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", own.getId());

        expectNotFound(own.getWorkspaceSlug(), member(memberId));
    }

    @Test
    void shouldGiveAPersonalSpaceTheInstanceTextForItsOwnerOnly() {
        setInstanceStatement();
        long spaceId = PersonalSpaceFixtures.insert(jdbc, memberId);
        String slug = Objects.requireNonNull(
                jdbc.queryForObject("SELECT slug FROM workspace WHERE id = ?", String.class, spaceId));

        assertThat(resources(slug, member(memberId)))
                .isEqualTo(new SupportResourcesDTO(INSTANCE_TEXT, SupportResourcesDTO.Source.INSTANCE));
        expectNotFound(slug, accountWithoutWorkspace());
    }

    @Test
    void shouldForgetTheWorkspaceTextWhenTheWorkspaceIsPurged() {
        setWorkspaceText(own);
        setWorkspaceText(other);

        lifecycle.purgeWorkspace(own.getWorkspaceSlug());

        assertThat(workspaces.findSupportResources(own.getId())).isEmpty();
        assertThat(workspaces.findSupportResources(other.getId())).contains(WORKSPACE_TEXT);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "operator_name = ' ' | ck_instance_settings_operator_not_blank",
                "operator_statement_url = '' | ck_instance_settings_operator_not_blank",
                "support_resources = E'\\n' | ck_instance_settings_operator_not_blank",
                "operator_not_employer = TRUE | ck_instance_settings_operator_not_employer",
            })
    void shouldKeepAnUnsetStatementNullAndTheDeclarationNamed(String assignment, String constraint) {
        jdbc.update("INSERT INTO instance_settings (id, silent_mode_engaged, version) VALUES (1, TRUE, 0)");

        assertThatThrownBy(() -> jdbc.update("UPDATE instance_settings SET " + assignment + " WHERE id = 1"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    void shouldRefuseABlankWorkspaceText() {
        assertThatThrownBy(() -> jdbc.update("UPDATE workspace SET support_resources = ' ' WHERE id = ?", own.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_workspace_support_resources_not_blank");
    }

    private void setInstanceStatement() {
        jdbc.update(
                "INSERT INTO instance_settings (id, silent_mode_engaged, version, operator_name,"
                        + " operator_statement_url, operator_not_employer, support_resources)"
                        + " VALUES (1, TRUE, 0, 'Example University', 'https://example.org/operator', TRUE, ?)",
                INSTANCE_TEXT);
    }

    private void setWorkspaceText(Workspace workspace) {
        jdbc.update("UPDATE workspace SET support_resources = ? WHERE id = ?", WORKSPACE_TEXT, workspace.getId());
    }

    private String accountWithoutWorkspace() {
        return member(Objects.requireNonNull(persistAccount("Outsider").getId()));
    }

    private static String member(long accountId) {
        return "mock-jwt-member-" + accountId;
    }

    private static String resourcesOf(String slug) {
        return "/workspaces/" + slug + "/support-resources";
    }

    private OperatorStatementDTO operator(String token) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/operator")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(OperatorStatementDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private SupportResourcesDTO resources(String slug, String token) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(resourcesOf(slug))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(SupportResourcesDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private void expectNotFound(String slug, String token) {
        webTestClient
                .get()
                .uri(resourcesOf(slug))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }
}
