package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * From this release a budget that nobody chose refuses paid calls. The upgrade gives each budget that is still empty a
 * choice, so no workspace stops: the instance default for a shared-model budget, otherwise no limit that no person
 * chose. A chosen budget stays.
 */
@Tag("database")
class WorkspaceBudgetChoiceEnforceMigrationTest {
    private static final String CHANGELOG = "-cycle-a-budget-choice-enforce.xml";
    private static final String CHANGE_SET = "'1797844500000-1'";
    private static final String BUDGETS = "SELECT id || '=' || coalesce(monthly_llm_budget_usd::text, '-') || '/'"
            + " || coalesce(monthly_llm_budget_unlimited_origin, '-') || ':'"
            + " || coalesce(monthly_byo_llm_budget_usd::text, '-') || '/'"
            + " || coalesce(monthly_byo_llm_budget_unlimited_origin, '-')"
            + " FROM workspace WHERE id BETWEEN 979711 AND 979715 ORDER BY id";

    /**
     * Workspaces of the previous release, which the roll of its upgrade can still create: both budgets empty, a
     * person's no limit beside an empty cap, two amounts with zero, and the two origins. A second run, as after a run
     * that stopped before Liquibase recorded it, fills only a workspace that is still empty.
     */
    @ParameterizedTest(name = "default {0}")
    @CsvSource({
        "'NULL, FALSE', -/UPGRADE",
        "'40.00, FALSE', 40.00/-",
        "'NULL, TRUE', -/ADMIN",
    })
    void shouldGiveEachEmptyBudgetAChoiceAndKeepEachChosenOne(String defaultValues, String emptyShared)
            throws Exception {
        var owner = database("budget_choice_enforce_");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        String[] values = defaultValues.split(", ");
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = " + values[0]
                        + ", new_workspace_llm_budget_unlimited = " + values[1] + " WHERE id = 1");
        PracticeMigrationFixture.execute(
                owner,
                insert(979711, "NULL", "NULL", "NULL", "NULL")
                        + insert(979712, "NULL", "'ADMIN'", "NULL", "NULL")
                        + insert(979713, "30.00", "NULL", "0.00", "NULL")
                        + insert(979714, "NULL", "'UPGRADE'", "NULL", "'ADMIN'"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(owner, BUDGETS))
                .containsExactly(
                        "979711=" + emptyShared + ":-/UPGRADE",
                        "979712=-/ADMIN:-/UPGRADE",
                        "979713=30.00/-:0.00/-",
                        "979714=-/UPGRADE:-/ADMIN");

        PracticeMigrationFixture.execute(
                owner,
                insert(979715, "NULL", "NULL", "NULL", "NULL")
                        + "UPDATE instance_llm_settings SET new_workspace_monthly_llm_budget_usd = 7.00,"
                        + " new_workspace_llm_budget_unlimited = FALSE WHERE id = 1;"
                        + "DELETE FROM databasechangelog WHERE id IN (" + CHANGE_SET + ");");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(owner, BUDGETS))
                .containsExactly(
                        "979711=" + emptyShared + ":-/UPGRADE",
                        "979712=-/ADMIN:-/UPGRADE",
                        "979713=30.00/-:0.00/-",
                        "979714=-/UPGRADE:-/ADMIN",
                        "979715=7.00/-:-/UPGRADE");
    }

    /** A suspended team workspace, so no job of the upgraded release works on it. */
    private static String insert(
            long id, String sharedUsd, String sharedOrigin, String ownProviderUsd, String ownProviderOrigin) {
        return "INSERT INTO workspace (id, account_login, account_type, display_name, slug, status,"
                + " monthly_llm_budget_usd, monthly_llm_budget_unlimited_origin, monthly_byo_llm_budget_usd,"
                + " monthly_byo_llm_budget_unlimited_origin) VALUES (" + id + ", 'budget-enforce-" + id + "', 'ORG',"
                + " 'Budget " + id + "', 'budget-enforce-" + id + "', 'SUSPENDED', " + sharedUsd + ", " + sharedOrigin
                + ", " + ownProviderUsd + ", " + ownProviderOrigin + ");";
    }

    private static TestDatabase database(String prefix) {
        String name = prefix + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }
}
