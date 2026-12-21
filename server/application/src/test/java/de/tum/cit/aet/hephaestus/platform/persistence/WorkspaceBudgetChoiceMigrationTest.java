package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Each monthly budget of a workspace becomes a choice. The upgrade keeps every amount and marks each empty budget as no
 * limit that no person chose, so no workspace stops calling models.
 */
@Tag("database")
class WorkspaceBudgetChoiceMigrationTest {
    private static final String CHANGELOG = "-cycle-a-budget-choice.xml";
    private static final String CONVERSION = "'1797834754395-2'";

    /**
     * The conversion seed runs on each release an upgrade can start from: the 1.0 baseline (v1.0.0-rc.1), a later
     * release before this change set, and a release that already has it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepEachAmountAndMarkEachEmptyBudgetAsNoLimitThatNoPersonChose(String release) throws Exception {
        var owner = database("budget_choice_seed_");
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = new Liquibase(
                                "db/master.xml",
                                new ClassLoaderResourceAccessor(),
                                DatabaseFactory.getInstance()
                                        .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, seed("workspace-budget-choice.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        // A second run of the conversion, as after a run that stopped before Liquibase recorded it, changes nothing.
        PracticeMigrationFixture.execute(owner, "DELETE FROM databasechangelog WHERE id IN (" + CONVERSION + ")");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("workspace-budget-choice.expect.sql"));
    }

    /** The database refuses an origin beside an amount, and an origin that the server cannot read. */
    @Test
    void shouldRefuseAnOriginBesideAnAmountOrAnUnknownOrigin() throws Exception {
        var owner = database("budget_choice_check_");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, seed("workspace-budget-choice.seed.sql"));

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner, "UPDATE workspace SET monthly_llm_budget_unlimited_origin = 'ADMIN' WHERE id = 979612"))
                .hasStackTraceContaining("ck_workspace_monthly_llm_budget_choice");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        "UPDATE workspace SET monthly_byo_llm_budget_unlimited_origin = 'ADMIN' WHERE id = 979613"))
                .hasStackTraceContaining("ck_workspace_monthly_byo_llm_budget_choice");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner,
                        "UPDATE workspace SET monthly_llm_budget_unlimited_origin = 'DEFAULT' WHERE id = 979611"))
                .hasStackTraceContaining("ck_workspace_monthly_llm_budget_unlimited_origin");
        // A person's no limit and a new workspace without a choice are both allowed.
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE workspace SET monthly_llm_budget_unlimited_origin = 'ADMIN',"
                        + " monthly_byo_llm_budget_unlimited_origin = NULL WHERE id = 979611");
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT monthly_llm_budget_unlimited_origin || '/' ||"
                                + " coalesce(monthly_byo_llm_budget_unlimited_origin, 'none')"
                                + " FROM workspace WHERE id = 979611"))
                .containsExactly("ADMIN/none");
    }

    /** A rollback keeps every amount, and the previous release reads each empty budget as no limit again. */
    @Test
    void shouldKeepEachAmountOnRollback() throws Exception {
        var owner = database("budget_choice_rollback_");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, seed("workspace-budget-choice.seed.sql"));
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT id || ':' || coalesce(monthly_llm_budget_usd::text, '-') || ':'"
                                + " || coalesce(monthly_byo_llm_budget_usd::text, '-')"
                                + " FROM workspace WHERE id BETWEEN 979611 AND 979614 ORDER BY id"))
                .containsExactly("979611:-:-", "979612:25.00:-", "979613:-:0.00", "979614:10.00:5.50");
        assertThat(PracticeMigrationFixture.column(
                        owner,
                        "SELECT count(*) FROM information_schema.columns WHERE table_name = 'workspace'"
                                + " AND column_name LIKE '%unlimited_origin'"))
                .containsExactly("0");
    }

    private static TestDatabase database(String prefix) {
        String name = prefix + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                WorkspaceBudgetChoiceMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
