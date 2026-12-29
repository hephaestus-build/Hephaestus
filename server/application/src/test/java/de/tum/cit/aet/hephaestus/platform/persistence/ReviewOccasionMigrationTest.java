package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReviewOccasionMigrationTest {
    private static final String CHANGELOG = "-feat-review-start-requests.xml";
    /** Each value of a decision, with the facts of its event that it repeats. */
    private static final String DECISION =
            "id,workspace_id,item_id,name,item_version,occurred_at,state,reason,decided_at,retry_at,last_attempted_at";

    /** PostgreSQL adds casts to a stored expression when it reads it again from a dump. */
    private static final String EVENT_TABLE = """
            SELECT column_name || '|' || data_type || '|' || is_nullable || '|' || coalesce(column_default,'')
              FROM information_schema.columns WHERE table_name='item_event'
            UNION ALL SELECT conname || '|' || regexp_replace(pg_get_constraintdef(oid),'::character varying|::text|[][()]','','g')
              FROM pg_constraint WHERE conrelid='item_event'::regclass AND contype<>'n'
            UNION ALL SELECT regexp_replace(indexdef,'::character varying|::text|[][()]','','g')
              FROM pg_indexes WHERE tablename='item_event'
            """;

    private static final String WAITING = "id='00000000-0000-0000-0000-000000992184'";

    @Test
    void shouldKeepAllDecisionsAndIsolateEachWorkspaceAcrossAnUpgradeAndRollback() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.execute(database, """
                INSERT INTO item_event(id,workspace_id,item_id,name,occurred_at,found_by,pending_fence,state,reason,decided_at,retry_at)
                VALUES ('00000000-0000-0000-0000-000000999984',992101,4,'scm.pull_request.edited',now(),'SYNC','fence','RECORDED',NULL,now(),now()),
                       ('00000000-0000-0000-0000-000000999985',992101,4,'scm.pull_request.edited',now(),'SYNC','later','WAITING','MODEL_UNAVAILABLE',now(),now()+interval '1 hour')
                """);
            PracticeMigrationFixture.execute(
                    database, "CREATE TABLE before_upgrade AS SELECT " + DECISION + " FROM item_event");
            var eventTable = PracticeMigrationFixture.column(database, EVENT_TABLE);
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, "SELECT DISTINCT state FROM review_occasion"))
                    .containsExactlyInAnyOrder("RECORDED", "WAITING", "STARTED", "WITHHELD", "EXPIRED");
            assertThat(differences(database, "before_upgrade", "review_occasion"))
                    .isEmpty();
            PracticeMigrationFixture.execute(
                    database,
                    "UPDATE item_event SET stop_reason='VERSION_MOVED',pin_due_at=NULL WHERE pending_fence='fence'");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE item_event SET stop_reason='REMOVED' WHERE pending_fence='fence'"))
                    .hasMessageContaining("event facts are immutable");
            PracticeMigrationFixture.execute(
                    database,
                    "UPDATE review_occasion SET state='WITHHELD',reason='VERSION_SUPERSEDED',retry_at=NULL WHERE id='00000000-0000-0000-0000-000000999984'");

            assertThat(PracticeMigrationFixture.column(database, "SELECT state FROM review_occasion WHERE " + WAITING))
                    .containsExactly("WAITING");

            PracticeMigrationFixture.execute(
                    database,
                    "UPDATE review_occasion SET reason='QUIET_WINDOW', " + "retry_at='2026-01-02T00:31:00Z' WHERE "
                            + WAITING);
            assertThat(PracticeMigrationFixture.column(database, "SELECT reason FROM review_occasion WHERE " + WAITING))
                    .containsExactly("QUIET_WINDOW");
            // Standalone history databases do not use the chart's default table grants.
            PracticeMigrationFixture.execute(database, "GRANT SELECT, UPDATE ON review_occasion TO hephaestus_app");
            try (var reader =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var sql = reader.createStatement()) {
                reader.setAutoCommit(false);
                sql.execute("SET LOCAL ROLE hephaestus_app");
                sql.execute("SET LOCAL hephaestus.owner_workspace = '992102'");
                assertThat(sql.executeUpdate("UPDATE review_occasion SET retry_at=NULL WHERE " + WAITING))
                        .isZero();
                try (var rows = sql.executeQuery(
                        "SELECT * FROM due_review_occasions('2026-01-02T00:31:00Z','-infinity','-infinity',true,100,0) WHERE event_id='00000000-0000-0000-0000-000000992184'")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("workspace_id")).isEqualTo(992101L);
                    assertThat(rows.getLong("item_id")).isEqualTo(4L);
                }
                sql.execute("SET LOCAL hephaestus.owner_workspace = '992101'");
                assertThat(sql.executeUpdate("UPDATE review_occasion SET retry_at=retry_at WHERE " + WAITING))
                        .isOne();
                assertThatThrownBy(() ->
                                sql.executeUpdate("UPDATE review_occasion SET workspace_id=992102 WHERE " + WAITING))
                        .isInstanceOfSatisfying(
                                SQLException.class,
                                error -> assertThat(error.getSQLState()).isEqualTo("42501"));
                reader.rollback();
            }
            PracticeMigrationFixture.execute(
                    database, "CREATE TABLE before_rollback AS SELECT " + DECISION + " FROM review_occasion");
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(differences(database, "before_rollback", "item_event")).isEmpty();
            assertThat(PracticeMigrationFixture.column(database, EVENT_TABLE))
                    .containsExactlyInAnyOrderElementsOf(eventTable);
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(differences(database, "before_rollback", "review_occasion"))
                    .isEmpty();
        }
    }

    /** The decisions that only one of the two tables holds. */
    private static List<@Nullable String> differences(TestDatabase database, String expected, String actual) {
        String one = "SELECT " + DECISION + " FROM " + expected;
        String other = "SELECT " + DECISION + " FROM " + actual;
        return PracticeMigrationFixture.column(
                database,
                "SELECT d::text FROM ((" + one + " EXCEPT " + other + ") UNION ALL (" + other + " EXCEPT " + one
                        + ")) d");
    }

    @Test
    void shouldKeepTheUnfinishedResultsCheckOfADecidedEventAndRefuseToLoseItOnRollback() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            // The release before left these unfinished: two decided events and one that waits. A third decided event is
            // done.
            PracticeMigrationFixture.execute(database, """
                INSERT INTO event_publication(id,listener_id,event_type,serialized_event,publication_date,completion_date)
                SELECT gen_random_uuid(),l.listener || '.on(' || t.type || ')',t.type,
                    jsonb_build_object('workspaceId',e.workspace_id,'eventId',e.id,'itemId',e.item_id)::text,now(),
                    CASE WHEN e.id='00000000-0000-0000-0000-000000992185' THEN now() END
                FROM item_event e,
                    (VALUES ('de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded')) t(type),
                    (VALUES ('de.tum.cit.aet.hephaestus.reviews.review.ItemEventReviewListener')) l(listener)
                WHERE e.id IN ('00000000-0000-0000-0000-000000992181','00000000-0000-0000-0000-000000992184',
                    '00000000-0000-0000-0000-000000992185','00000000-0000-0000-0000-000000992188')
                """);
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT id::text FROM review_occasion WHERE wake_id IS NOT NULL"))
                    .containsExactlyInAnyOrder(
                            "00000000-0000-0000-0000-000000992181", "00000000-0000-0000-0000-000000992188");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Finish the pending review requests");
        }
    }
}
