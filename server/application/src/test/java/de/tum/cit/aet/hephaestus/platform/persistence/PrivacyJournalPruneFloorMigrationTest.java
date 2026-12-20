package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The journal's prune boundary is one instance row, and its rollback drops it. */
@Tag("database")
class PrivacyJournalPruneFloorMigrationTest {

    private static final String CHANGELOG = "-feat-journal-prune-floor.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldKeepOneBoundaryRowAndDropItOnRollback(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("prune_floor_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            PracticeMigrationFixture.execute(
                    database, "INSERT INTO privacy_journal_prune_floor(id,pruned_before) VALUES(1,now())");

            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "INSERT INTO privacy_journal_prune_floor(id,pruned_before) VALUES(2,now())"))
                    .as("the instance has one boundary")
                    .hasMessageContaining("ck_privacy_journal_prune_floor_singleton");

            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);

            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT to_regclass('public.privacy_journal_prune_floor')::text"))
                    .containsExactly((String) null);
        }
    }
}
