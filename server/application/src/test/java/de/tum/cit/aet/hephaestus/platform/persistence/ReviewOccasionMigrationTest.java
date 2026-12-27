package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ReviewOccasionMigrationTest {
    private static final String CHANGELOG = "-feat-review-start-requests.xml";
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
                INSERT INTO item_event(id,workspace_id,item_id,name,occurred_at,found_by,pending_fence,state,decided_at,retry_at)
                VALUES ('00000000-0000-0000-0000-000000999984',992101,4,'scm.pull_request.edited',now(),'SYNC','fence','RECORDED',now(),now())
                """);
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, "SELECT DISTINCT state FROM review_occasion"))
                    .containsExactlyInAnyOrder("RECORDED", "WAITING", "STARTED", "WITHHELD", "EXPIRED");
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT count(*)::text FROM item_event e LEFT JOIN review_occasion q ON q.event_id=e.id
                WHERE ROW(e.workspace_id,e.item_id,e.name,e.item_version,e.occurred_at,e.state,e.reason,e.decided_at,e.retry_at,e.last_attempted_at)
                    IS DISTINCT FROM ROW(q.workspace_id,q.item_id,q.name,q.item_version,q.occurred_at,q.state,q.reason,q.decided_at,q.retry_at,q.last_attempted_at)
                """)).containsExactly("0");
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
            assertThat(
                            PracticeMigrationFixture.column(
                                    database,
                                    "DELETE FROM review_occasion WHERE id='00000000-0000-0000-0000-000000992187' RETURNING state"))
                    .hasSize(1);
            assertThat(PracticeMigrationFixture.column(database, """
                SELECT event_id::text FROM missing_review_occasions(now()+interval '2 minutes','2026-02-01',100,0)
                """)).isEmpty();
            PracticeMigrationFixture.execute(database, """
                INSERT INTO review_occasion(id,workspace_id,item_id,event_id,name,item_version,occurred_at,state,reason,decided_at)
                SELECT id,workspace_id,item_id,id,name,item_version,occurred_at,state,reason,decided_at FROM item_event
                WHERE id='00000000-0000-0000-0000-000000992187'
                """);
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
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, "SELECT reason FROM item_event WHERE " + WAITING))
                    .containsExactly("QUIET_WINDOW");
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            database,
                            "SELECT reason FROM review_occasion WHERE retry_at='2026-01-02T00:31:00Z' AND " + WAITING))
                    .containsExactly("QUIET_WINDOW");
        }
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
