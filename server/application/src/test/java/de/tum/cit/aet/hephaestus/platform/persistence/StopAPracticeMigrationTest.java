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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/**
 * A practice can be stopped (ADR 0118, amendment of 2026-12-22). The upgrade changes no row. The previous release
 * cannot read a stopped practice or the new stop reason, so the rollback refuses while one is stored.
 */
@Tag("database")
class StopAPracticeMigrationTest {
    private static final String CHANGELOG = "-feat-stop-a-practice.xml";
    private static final String CONTEXT = "prod";
    private static final String CHECKS = """
            SELECT conname || ' ' || convalidated FROM pg_constraint
            WHERE conname IN ('ck_practice_state', 'ck_practice_stopped_at', 'ck_feedback_stop_reason',
                              'ck_feedback_copy_stop_reason')
            ORDER BY conname""";
    private static final String STATES =
            "SELECT id || ' ' || state FROM practice WHERE id IN (985021, 985022) ORDER BY id";

    private static final String DEFINITION = """
            '{"name":"Stop practice","criteria":"Explain the purpose.","about":"AUTHOR",
              "reviewOn":{"events":["scm.pull_request.opened"],"state":{}},"appliesWhen":null,
              "reads":{"contract":"3.0.0","sources":[{"source":"scm.pull-request.core","need":"REQUIRED"}]},
              "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"script":null,"scan":null,
              "lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,
              "visual":null,"guide":null}}'""";

    @Test
    void shouldAdmitAStoppedPracticeAndRefuseTheRollbackWhileOneIsStored() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "stop_a_practice_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(database, seed());

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);

            assertThat(rows(database, STATES)).containsExactly("985021 ACTIVE", "985022 DRAFT");
            assertThat(rows(database, CHECKS))
                    .containsExactly(
                            "ck_feedback_copy_stop_reason true",
                            "ck_feedback_stop_reason true",
                            "ck_practice_state true",
                            "ck_practice_stopped_at true");

            // A stopped practice always knows since when, and no other state is admitted.
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE practice SET state = 'STOPPED' WHERE id = 985021"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("ck_practice_stopped_at");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE practice SET state = 'PAUSED' WHERE id = 985021"))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("ck_practice_state");

            PracticeMigrationFixture.execute(
                    database, "UPDATE practice SET state = 'STOPPED', stopped_at = now() WHERE id = 985021");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("Resume each stopped practice");
            liquibase.getDatabase().rollback();
            assertThat(rows(database, STATES)).containsExactly("985021 STOPPED", "985022 DRAFT");

            // The way out that the refusal names: after the resume, the same rollback works.
            PracticeMigrationFixture.execute(database, "UPDATE practice SET state = 'ACTIVE' WHERE id = 985021");
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(rows(database, STATES)).containsExactly("985021 ACTIVE", "985022 DRAFT");
            assertThat(rows(
                            database,
                            "SELECT column_name FROM information_schema.columns"
                                    + " WHERE table_name = 'practice' AND column_name = 'stopped_at'"))
                    .isEmpty();
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE practice SET state = 'STOPPED' WHERE id = 985021"))
                    .isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    void shouldRefuseTheRollbackWhileFeedbackRecordsThatItsPracticeWasStopped() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "stop_a_practice_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(database, seed());

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            PracticeMigrationFixture.execute(database, """
                    UPDATE feedback SET state = 'WITHHELD', stop_reason = 'PRACTICE_STOPPED' WHERE workspace_id = 985001;
                    UPDATE feedback_copy SET state = 'WITHHELD', stop_reason = 'PRACTICE_STOPPED'
                    WHERE workspace_id = 985001;""");

            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
            liquibase.getDatabase().rollback();
            assertThat(rows(database, "SELECT stop_reason FROM feedback_copy WHERE workspace_id = 985001"))
                    .containsExactly("PRACTICE_STOPPED");
        }
    }

    private static List<@Nullable String> rows(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    /** One practice in use with a piece of feedback that waits, and one draft. */
    private static String seed() {
        return """
                SET session_replication_role = replica;
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES (985001,'stop-a-practice','Stop','stop-a-practice','ORG','ACTIVE');
                INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,state)
                VALUES (985021,985001,'in-use','scm.pull_request',985031,'ACTIVE'),
                       (985022,985001,'a-draft','scm.pull_request',985032,'DRAFT');
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                VALUES (985031,985001,985021,1,%1$s::jsonb),
                       (985032,985001,985022,1,%1$s::jsonb);
                INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state)
                VALUES ('00000000-0000-0000-0000-000000985c01',985001,'00000000-0000-0000-0000-000000985b01',
                        985041,985051,'ON_WORK','READY');
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_marker)
                VALUES ('00000000-0000-0000-0000-000000985d01',985001,'00000000-0000-0000-0000-000000985c01',
                        'SUMMARY',0,'PLANNED','key-1','marker-1');
                SET session_replication_role = DEFAULT;
                """.formatted(DEFINITION);
    }
}
