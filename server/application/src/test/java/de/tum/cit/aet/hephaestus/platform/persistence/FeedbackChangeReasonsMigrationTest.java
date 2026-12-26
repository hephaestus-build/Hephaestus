package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;

@Tag("database")
class FeedbackChangeReasonsMigrationTest {
    private static final String CHANGELOG = "-feat-feedback-change-reasons.xml";
    private static final String CONTEXT = "prod";
    private static final String ORIGINAL = "REVIEWED_VERSION_CHANGED";
    private static final List<String> CHANGES =
            List.of("WORK_CHANGED", "PRACTICE_CHANGED", "WORK_AND_PRACTICE_CHANGED");

    @ParameterizedTest
    @ValueSource(strings = {"feedback", "feedback_copy"})
    void shouldPreserveTheOldReasonAndProtectNewOnesOnRollback(String table) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "change_reasons_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,stop_reason)
                VALUES ('00000000-0000-0000-0000-000000985c01',985001,'00000000-0000-0000-0000-000000985b01',
                        985041,985051,'ON_WORK','WITHHELD','REVIEWED_VERSION_CHANGED');
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,stop_reason)
                VALUES ('00000000-0000-0000-0000-000000985d01',985001,'00000000-0000-0000-0000-000000985c01',
                        'SUMMARY',0,'WITHHELD','key-1','marker-1','REVIEWED_VERSION_CHANGED');
                SET session_replication_role = DEFAULT;
                """);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            String read = "SELECT stop_reason FROM " + table + " WHERE workspace_id = 985001";
            assertThat(PracticeMigrationFixture.column(database, read)).containsExactly(ORIGINAL);
            assertThatThrownBy(() -> write(database, table, "UNKNOWN_REASON"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("ck_" + table + "_stop_reason");
            for (var reason : CHANGES) {
                write(database, table, reason);
                assertThat(PracticeMigrationFixture.column(database, read)).containsExactly(reason);
            }
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining(table + " contains feedback reasons");
            liquibase.getDatabase().rollback();
            assertThat(PracticeMigrationFixture.column(database, read)).containsExactly(CHANGES.getLast());

            write(database, table, ORIGINAL);
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, read)).containsExactly(ORIGINAL);
            for (var reason : CHANGES) {
                assertThatThrownBy(() -> write(database, table, reason))
                        .isInstanceOf(DataAccessException.class)
                        .hasStackTraceContaining("ck_" + table + "_stop_reason");
            }
        }
    }

    private static void write(TestDatabase database, String table, String reason) {
        PracticeMigrationFixture.execute(
                database, "UPDATE " + table + " SET stop_reason = '" + reason + "' WHERE workspace_id = 985001");
    }
}
