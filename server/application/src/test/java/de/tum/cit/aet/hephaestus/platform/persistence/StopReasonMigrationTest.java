package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class StopReasonMigrationTest {
    private static final String CHANGELOG = "-feat-stop-reasons-of-a-review.xml";
    private static final String CONTEXT = "prod";
    private static final List<String> REASONS = List.of(
            "LINKED_WORK_NOT_ACCESSIBLE", "CALL_UNKNOWN", "WORKFLOW_FAILED", "EVIDENCE_NOT_READ", "ENGINE_CHANGED");
    private static final List<String> WRITES = List.of(
            "UPDATE review SET stop_reason = '%s'",
            "UPDATE review_practice SET reason = '%s'", "UPDATE review_item SET reason = '%s'", """
            UPDATE review_item SET state = 'STAGED', reason = NULL, staged_attempt = 0,
            staged_payload = '{"evidence":{"nonResults":[{"reason":"%s"}]}}'
            """, """
            UPDATE review_job SET capture = '{"nonResults":[{"reason":"%s"}]}'
            """);
    private static final String ROWS = """
            SELECT jsonb_build_array(to_jsonb(r), to_jsonb(p), to_jsonb(i), to_jsonb(j))::text
            FROM review r JOIN review_practice p ON p.workspace_id = r.workspace_id AND p.review_id = r.id
            JOIN review_item i ON i.workspace_id = r.workspace_id AND i.review_id = r.id AND i.practice_id = p.practice_id
            JOIN review_job j ON j.workspace_id = r.workspace_id AND j.review_id = r.id
            WHERE r.workspace_id = 985001
            """;
    private static final String CHECK = """
            SELECT convalidated::text || ' ' || pg_get_constraintdef(oid) FROM pg_constraint
            WHERE conrelid = 'review'::regclass AND conname = 'ck_review_stop_reason'
            """;
    private static final String HISTORY =
            "SELECT id FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "' ORDER BY orderexecuted";

    @Test
    void shouldRefuseRollbackBeforeChangingAnythingWhileARecordHasANewReason() throws Exception {
        String name = "stop_reasons_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        // Production migrates as the owner. Only the rows of this test need the administrator.
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,stop_reason,
                                   ordered_at,completed_at,version_kind,audience)
                VALUES ('00000000-0000-0000-0000-000000985001',985001,1,'scm.pull_request','ITEM','v1','REQUEST',
                        'PARTIAL','EXECUTION_INCOMPLETE',now(),now(),'ITEM_REVISION','PERSONAL');
                INSERT INTO review_practice(review_id,workspace_id,practice_id,status,reason,level)
                VALUES ('00000000-0000-0000-0000-000000985001',985001,1,'WITHHELD','EXECUTION_INCOMPLETE','ITEM');
                INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,state,reason)
                VALUES ('00000000-0000-0000-0000-000000985001',985001,1,1,'scm.pull_request','WITHHELD','EXECUTION_INCOMPLETE');
                INSERT INTO review_job(id,review_id,workspace_id,submitted_at,trace_id,input,config_snapshot,run_id)
                VALUES (gen_random_uuid(),'00000000-0000-0000-0000-000000985001',985001,now(),repeat('f',32),'{}','{}',gen_random_uuid());
                SET session_replication_role = DEFAULT;
                """);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var earlierCheck = PracticeMigrationFixture.column(database, CHECK);
            var earlierRows = PracticeMigrationFixture.column(database, ROWS);
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
            var history = PracticeMigrationFixture.column(database, HISTORY);
            var check = PracticeMigrationFixture.column(database, CHECK);
            assertThat(history).hasSize(2);
            assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(earlierRows);
            assertThat(check).singleElement().asString().startsWith("true ").contains(REASONS);
            for (int place = 0; place < WRITES.size(); place++) {
                String write = WRITES.get(place);
                String reason = REASONS.get(place);
                write(database, write, reason);
                var rows = PracticeMigrationFixture.column(database, ROWS);
                assertThat(rows).singleElement().asString().containsOnlyOnce(reason);
                assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG))
                        .as("Rollback after %s with %s", write, reason)
                        .hasStackTraceContaining("a review uses a stop reason");
                liquibase.getDatabase().rollback();
                assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEqualTo(history);
                assertThat(PracticeMigrationFixture.column(database, CHECK)).isEqualTo(check);
                assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(rows);
                write(database, write, "EXECUTION_INCOMPLETE");
            }

            // The loop leaves a staged item and a capture without a new reason, which the earlier release also reads.
            var before = PracticeMigrationFixture.column(database, ROWS);
            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, HISTORY)).isEmpty();
            assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(before);
            assertThat(PracticeMigrationFixture.column(database, CHECK)).isEqualTo(earlierCheck);
        }
    }

    private static void write(TestDatabase database, String update, String reason) {
        // Only the stored value matters here. The application cannot edit a finished review.
        PracticeMigrationFixture.execute(
                database,
                "SET session_replication_role = replica; " + update.formatted(reason)
                        + " WHERE workspace_id = 985001; SET session_replication_role = DEFAULT;");
    }
}
