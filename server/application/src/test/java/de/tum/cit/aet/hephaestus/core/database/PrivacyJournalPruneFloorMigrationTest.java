package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The journal's prune boundary, and the rollback guard for forgotten personal goals: a rollback past this release
 * would reach the personal goal receipt migration, whose rollback cannot hold a receipt. The guard stops first and
 * names the receipts, and the receipts and goals stay.
 */
@Tag("database")
class PrivacyJournalPruneFloorMigrationTest {

    private static final String CHANGELOG = "-feat-journal-prune-floor.xml";
    private static final long KEPT = 979301;
    private static final long FORGOTTEN = 979302;

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldNameTheForgottenGoalReceiptsWhenTheyStopARollback(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("prune_floor_receipt_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            String kept = UUID.randomUUID().toString();
            String forgotten = UUID.randomUUID().toString();
            PracticeMigrationFixture.execute(database, """
                    INSERT INTO account(id,display_name) VALUES(%1$d,'Kept'),(%2$d,'Forgotten');
                    INSERT INTO personal_goal(account_id,goal_id,words,revision)
                    VALUES(%1$d,'%3$s','Ship smaller pull requests',1),(%2$d,'%4$s',NULL,2);
                    INSERT INTO privacy_journal_prune_floor(id,pruned_before) VALUES(1,now());
                    """.formatted(KEPT, FORGOTTEN, kept, forgotten));

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG))
                    .hasMessageContaining("personal goal recovery cannot be rolled back")
                    .hasMessageContaining("1 forgotten-goal receipts exist");

            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT account_id || '/' || goal_id || '/' || coalesce(words, '-') FROM personal_goal"
                                    + " WHERE account_id IN (" + KEPT + "," + FORGOTTEN + ") ORDER BY account_id"))
                    .as("the refusal keeps the receipt and the current goal")
                    .containsExactly(
                            KEPT + "/" + kept + "/Ship smaller pull requests", FORGOTTEN + "/" + forgotten + "/-");
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT count(*)::text FROM privacy_journal_prune_floor"))
                    .as("the refusal keeps the prune boundary")
                    .containsExactly("1");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldRollBackWhenNoGoalWasForgotten(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("prune_floor_clean_" + context);
        PracticeMigrationFixture.upgradeBefore(database, context, CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            PracticeMigrationFixture.execute(database, """
                    INSERT INTO account(id,display_name) VALUES(%1$d,'Kept');
                    INSERT INTO personal_goal(account_id,goal_id,words,revision)
                    VALUES(%1$d,'%2$s','Ship smaller pull requests',1);
                    """.formatted(KEPT, UUID.randomUUID()));

            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);

            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT to_regclass('public.privacy_journal_prune_floor')::text"))
                    .containsExactly((String) null);
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT count(*)::text FROM personal_goal WHERE account_id = " + KEPT))
                    .containsExactly("1");
        }
    }
}
