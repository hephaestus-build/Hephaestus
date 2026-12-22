package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** An erasure that an earlier release admitted keeps its wait and has no bound, and the rollback ends the new wait. */
@Tag("database")
class ErasureOpenWritesMigrationTest {
    private static final String CHANGELOG = "-fix-erasure-waits-for-open-writers.xml";
    private static final String EARLIER = "00000000-0000-0000-0000-000000679301";
    private static final String WAITING = "00000000-0000-0000-0000-000000679302";

    @Test
    void shouldKeepAnEarlierRequestAndEndTheNewWaitOnRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "erasure_open_writes_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        insert(database, EARLIER, "MENTOR_RETRACT");

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));

        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT waiting_for || ',' || (open_writes_bound IS NULL AND selected_again_at IS NULL"
                                + " AND listed_copies_json IS NULL)"
                                + " FROM person_data_request WHERE id='" + EARLIER + "'"))
                .containsExactly("MENTOR_RETRACT,true");
        insert(database, WAITING, "OPEN_WRITES");
        assertThatThrownBy(() -> insert(database, UUID.randomUUID().toString(), "SOMETHING_ELSE"))
                .hasStackTraceContaining("ck_person_data_request_waiting_for");

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));

        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT concat_ws(',', state, waiting_for, waiting_since, next_check_at)"
                                + " FROM person_data_request WHERE id='" + WAITING + "'"))
                .as("the earlier release runs the request again on its next pass")
                .containsExactly("ERASING");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT waiting_for FROM person_data_request WHERE id='" + EARLIER + "'"))
                .containsExactly("MENTOR_RETRACT");
    }

    private interface Migration {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, Migration migration) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            migration.run(liquibase);
        }
    }

    private static void insert(TestDatabase database, String id, String waitingFor) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,version,
                    waiting_for,waiting_since,next_check_at)
                VALUES('%s','ERASING','{}','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + INTERVAL '2 days',0,
                    '%s',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP);
                """.formatted(id, waitingFor));
    }
}
