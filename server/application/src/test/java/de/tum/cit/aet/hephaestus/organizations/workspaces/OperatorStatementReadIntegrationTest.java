package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.operator.OperatorStatementDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.SupportResourcesDTO;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
    @FixtureSql.Rows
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
    void shouldAnswerNothingSetWithoutCreatingTheRow() {
        assertThat(operator(accountWithoutWorkspace())).isEqualTo(new OperatorStatementDTO(null, null, null));
        assertThat(resources(own.getWorkspaceSlug(), member(memberId))).isEqualTo(new SupportResourcesDTO(null, null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operator_statement", Long.class))
                .isZero();
    }

    @Test
    void shouldShowTheOperatorStatementToAPersonWithoutAWorkspace() {
        setInstanceStatement();

        assertThat(operator(accountWithoutWorkspace()))
                .isEqualTo(
                        new OperatorStatementDTO("Example University", "https://example.org/operator", INSTANCE_TEXT));
        webTestClient
                .get()
                .uri("/operator")
                .headers(headers -> headers.setBearerAuth(accountWithoutWorkspace()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(3);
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

    @Test
    void shouldAnswerAnOutsiderAsForAMissingWorkspace() {
        setWorkspaceText(own);

        expectNotFound(own.getWorkspaceSlug(), accountWithoutWorkspace());
    }

    @Test
    void shouldLetAnInstanceAdminReadWithoutMembership() {
        setWorkspaceText(own);
        long adminId =
                Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());

        grantEmergencyAccess(own, adminId);
        assertThat(resources(emergencyAddress(own), "mock-jwt-verified-admin-" + adminId)
                        .text())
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

        purgeIdle(lifecycle, own.getWorkspaceSlug());

        assertThat(workspaces.findSupportResources(own.getId())).isEmpty();
        assertThat(workspaces.findSupportResources(other.getId())).contains(WORKSPACE_TEXT);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "name = ' ' | ck_operator_statement_not_blank",
                "statement_url = '' | ck_operator_statement_not_blank",
                "support_resources = E'\\n' | ck_operator_statement_not_blank",
            })
    void shouldKeepAnUnsetStatementNull(String assignment, String constraint) {
        jdbc.update("INSERT INTO operator_statement (organization_id) VALUES (current_organization())");

        assertThatThrownBy(() -> jdbc.update("UPDATE operator_statement SET " + assignment
                        + " WHERE organization_id = current_organization()"))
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
                "INSERT INTO operator_statement (organization_id, name, statement_url, support_resources)"
                        + " VALUES (current_organization(), 'Example University', 'https://example.org/operator', ?)",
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
