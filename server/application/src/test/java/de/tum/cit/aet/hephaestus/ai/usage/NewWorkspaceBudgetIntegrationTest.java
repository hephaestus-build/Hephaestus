package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The instance default for the shared-model budget of a new workspace: its API, and the copy that both creation
 * entry points make. The PAT registry and GitHub and GitLab provisioning create through {@code WorkspaceService};
 * the GitHub installation adoption creates through {@link AccountWorkspaces}.
 */
@Tag("integration")
class NewWorkspaceBudgetIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";
    private static final String DEFAULT = "/admin/llm/new-workspace-budget";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private AccountWorkspaces accountWorkspaces;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    /**
     * The default is one instance row. Every other test that creates a workspace expects it unset, so each test here
     * leaves it as it found it.
     */
    @AfterEach
    void unsetTheDefault() {
        jdbc.update("UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = NULL,"
                + " new_workspace_llm_budget_unlimited = FALSE");
    }

    @Test
    void shouldRollBackWorkspaceCreationWhenTheBudgetWriteFails() {
        put(Map.of("monthlyBudgetUsd", "912.34"));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute(
                "ALTER TABLE llm_budget ADD CONSTRAINT test_refuse_default CHECK (monthly_usd <> 912.34) NOT VALID");
        try {
            assertThatThrownBy(() -> createdByTheInstallation("nwb-refused"))
                    .hasStackTraceContaining("test_refuse_default");
            assertThat(owner.queryForList("SELECT id FROM workspace WHERE slug = 'nwb-refused'"))
                    .isEmpty();
        } finally {
            owner.execute("ALTER TABLE llm_budget DROP CONSTRAINT test_refuse_default");
        }
    }

    @Test
    void shouldStartANewWorkspaceWithTheDefaultAmountAndLeaveTheOwnProviderCapUnchosen() {
        NewWorkspaceBudgetDTO set = put(Map.of("monthlyBudgetUsd", "40.00"));
        assertThat(set.choice()).isEqualTo(LlmBudgetChoice.LIMIT);
        assertThat(set.monthlyBudgetUsd()).isEqualByComparingTo("40.00");

        assertThat(purses(createdByTheService("nwb-amount"))).isEqualTo("40.00/-:-/-");
        assertThat(purses(createdByTheInstallation("nwb-amount-gh"))).isEqualTo("40.00/-:-/-");
    }

    @Test
    void shouldStartANewWorkspaceWithNoLimitAsAPersonsChoice() {
        NewWorkspaceBudgetDTO set = put(Map.of("unlimited", true));
        assertThat(set.choice()).isEqualTo(LlmBudgetChoice.NO_LIMIT);
        assertThat(set.monthlyBudgetUsd()).isNull();

        assertThat(purses(createdByTheService("nwb-no-limit"))).isEqualTo("-/ADMIN:-/-");
        assertThat(purses(createdByTheInstallation("nwb-no-limit-gh"))).isEqualTo("-/ADMIN:-/-");
    }

    @Test
    void shouldStartANewWorkspaceWithABudgetOfZeroWhenTheDefaultIsZero() {
        NewWorkspaceBudgetDTO set = put(Map.of("monthlyBudgetUsd", "0"));
        assertThat(set.choice()).isEqualTo(LlmBudgetChoice.LIMIT);
        assertThat(set.monthlyBudgetUsd()).isEqualByComparingTo("0");

        assertThat(purses(createdByTheService("nwb-zero"))).isEqualTo("0.00/-:-/-");
        assertThat(purses(createdByTheInstallation("nwb-zero-gh"))).isEqualTo("0.00/-:-/-");
    }

    /** The database does not check the pair, so a row can hold both; the amount wins, as it does on a workspace. */
    @Test
    void shouldLetAStoredAmountWinOverTheNoLimitFlag() {
        // Test cleanup can remove the instance settings row.
        jdbc.update("""
                INSERT INTO instance_llm_settings
                    (id, allow_workspace_connections, new_workspace_monthly_llm_budget_usd,
                     new_workspace_llm_budget_unlimited)
                VALUES (1, TRUE, 25.00, TRUE)
                ON CONFLICT (id) DO UPDATE SET
                    new_workspace_monthly_llm_budget_usd = EXCLUDED.new_workspace_monthly_llm_budget_usd,
                    new_workspace_llm_budget_unlimited = EXCLUDED.new_workspace_llm_budget_unlimited
                """);

        NewWorkspaceBudgetDTO read = get();
        assertThat(read.choice()).isEqualTo(LlmBudgetChoice.LIMIT);
        assertThat(read.monthlyBudgetUsd()).isEqualByComparingTo("25.00");
        assertThat(purses(createdByTheService("nwb-both"))).isEqualTo("25.00/-:-/-");
        assertThat(purses(createdByTheInstallation("nwb-both-gh"))).isEqualTo("25.00/-:-/-");
    }

    @Test
    void shouldLeaveANewWorkspaceUnchosenAfterTheDefaultIsCleared() {
        put(Map.of("monthlyBudgetUsd", "40.00"));

        NewWorkspaceBudgetDTO cleared = webTestClient
                .delete()
                .uri(DEFAULT)
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(NewWorkspaceBudgetDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(cleared).choice()).isEqualTo(LlmBudgetChoice.NOT_CHOSEN);

        assertThat(purses(createdByTheService("nwb-not-set"))).isEqualTo("-/-:-/-");
        assertThat(purses(createdByTheInstallation("nwb-not-set-gh"))).isEqualTo("-/-:-/-");
        assertThat(get().choice()).isEqualTo(LlmBudgetChoice.NOT_CHOSEN);
    }

    @Test
    void shouldNeverChangeAWorkspaceThatExistsAlready() {
        Workspace existing = createdByTheService("nwb-existing");

        put(Map.of("monthlyBudgetUsd", "40.00"));

        assertThat(purses(existing)).isEqualTo("-/-:-/-");
        assertThat(get().monthlyBudgetUsd()).isEqualByComparingTo("40.00");
    }

    @Test
    void shouldRecordEachChangeInTheAuditLog() {
        long before =
                Objects.requireNonNull(jdbc.queryForObject("SELECT coalesce(max(id), 0) FROM auth_event", Long.class));

        put(Map.of("monthlyBudgetUsd", "41.37"));
        put(Map.of("unlimited", true));
        webTestClient
                .delete()
                .uri(DEFAULT)
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(jdbc.queryForList(
                        "SELECT coalesce(details::jsonb ->> 'newWorkspaceMonthlyBudgetUsd', '-') || '/'"
                                + " || (details::jsonb ->> 'newWorkspaceBudgetUnlimited') FROM auth_event"
                                + " WHERE event_type = 'LLM_SETTINGS_CHANGED' AND id > ?"
                                + " AND details::jsonb ->> 'newWorkspaceBudgetUnlimited' IS NOT NULL ORDER BY id",
                        String.class,
                        before))
                .containsExactly("41.37/false", "-/true", "-/false");
    }

    @Test
    void shouldRefuseABodyWithoutOneChoiceAndKeepTheDefault() {
        put(Map.of("monthlyBudgetUsd", "40.00"));

        send(ADMIN_TOKEN, Map.of())
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.BUDGET_CHOICE_REQUIRED.uri().toString());
        send(ADMIN_TOKEN, Map.of("monthlyBudgetUsd", "-1.00"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(get().monthlyBudgetUsd()).isEqualByComparingTo("40.00");
    }

    @Test
    void shouldRefuseAnyoneWhoIsNotAnInstanceAdmin() {
        webTestClient
                .get()
                .uri(DEFAULT)
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        send(MENTOR_TOKEN, Map.of("unlimited", true))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri(DEFAULT)
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(get().choice()).isEqualTo(LlmBudgetChoice.NOT_CHOSEN);
    }

    private NewWorkspaceBudgetDTO put(Map<String, Object> body) {
        return Objects.requireNonNull(send(ADMIN_TOKEN, body)
                .expectStatus()
                .isOk()
                .expectBody(NewWorkspaceBudgetDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private ResponseSpec send(String token, Map<String, Object> body) {
        return webTestClient
                .put()
                .uri(DEFAULT)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private NewWorkspaceBudgetDTO get() {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(DEFAULT)
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(NewWorkspaceBudgetDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** Through the service itself: the fixture's {@code createWorkspace} would choose the budgets afterwards. */
    private Workspace createdByTheService(String slug) {
        User owner = persistUser(slug + "-owner");
        return workspaceService.createWorkspace(
                slug, "New workspace budget " + slug, slug + "-org", AccountType.ORG, owner.getId());
    }

    private Workspace createdByTheInstallation(String slug) {
        long created = Objects.requireNonNull(new TransactionTemplate(transactionManager)
                .execute(status -> accountWorkspaces.create(slug + "-org", AccountType.ORG, slug, null, null)));
        return workspaceRepository.findById(created).orElseThrow();
    }

    /** {@code amount/origin:amount/origin} of the shared purse, then the own-provider purse, as stored. */
    private String purses(Workspace workspace) {
        return Objects.requireNonNull(
                jdbc.queryForObject(
                        "SELECT string_agg(coalesce(monthly_usd::text, '-') || '/' || coalesce(origin, '-'), ':' ORDER BY purse) FROM public.llm_workspace_budgets(?, NULL)",
                        String.class,
                        workspace.getId()),
                "The workspace budget query must return both budgets");
    }
}
