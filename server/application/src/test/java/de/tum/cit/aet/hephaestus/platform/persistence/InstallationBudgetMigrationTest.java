package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

@Tag("database")
class InstallationBudgetMigrationTest {
    private static final String CHANGELOG = "-cycle-a-installation-budget.xml";

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSeedOnlyAnUpgradeAndPreserveTheChoiceOnReplay(boolean upgrade) throws Exception {
        var database = TestDatabaseCleanup.createDatabase("installation_budget_" + upgrade);
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        if (upgrade)
            PracticeMigrationFixture.execute(
                    database, "INSERT INTO account(id, display_name) VALUES (973421, 'Administrator')");
        String row =
                "SELECT origin || '/' || coalesce(monthly_usd::text, 'none') || '/' || version FROM llm_budget WHERE purse='INSTALLATION'";
        for (int pass = 0; pass < 2; pass++) {
            try (var connection =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var liquibase = new Liquibase(
                            "db/master.xml",
                            new ClassLoaderResourceAccessor(),
                            DatabaseFactory.getInstance()
                                    .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            }
            if (!upgrade)
                assertThat(PracticeMigrationFixture.column(database, row)).isEmpty();
            else
                assertThat(PracticeMigrationFixture.column(database, row))
                        .containsExactly(pass == 0 ? "UPGRADE/none/0" : "ADMIN/2.50/1");
            if (pass == 0) {
                if (upgrade) {
                    assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                                    database, "UPDATE llm_budget SET monthly_usd=2.50 WHERE purse='INSTALLATION'"))
                            .isInstanceOf(DataIntegrityViolationException.class)
                            .hasMessageContaining("ck_llm_budget_upgrade");
                }
                PracticeMigrationFixture.execute(database, """
                    UPDATE llm_budget SET origin='ADMIN', monthly_usd=2.50, version=1 WHERE purse='INSTALLATION';
                    DELETE FROM databasechangelog WHERE id='1797839403000-1' AND author='hephaestus';
                    """);
            }
        }
    }
}
