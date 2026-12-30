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
import liquibase.changelog.ChangeSet;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("database")
class QueuedFeedbackEditsMigrationTest {

    private static final String SCHEMA = """
            SELECT table_name || '.' || column_name || ' ' || data_type || ' ' || is_nullable
            FROM information_schema.columns WHERE table_schema='public' ORDER BY 1
            """;
    private static final String CHANGELOG = "SELECT to_jsonb(c)::text FROM databasechangelog c ORDER BY orderexecuted";
    private static final String ACTIONS = "SELECT to_jsonb(a)::text FROM agent_action a ORDER BY id";

    @ParameterizedTest
    @CsvSource({
        "false, EDIT_FEEDBACK, EDIT, false",
        "false, EDIT_FEEDBACK, EDIT, true",
        "false, DELIVER_FEEDBACK, READBACK, false",
        "true, WORK_COMMENT, EDIT, false",
        "true, WORK_COMMENT, READBACK, false"
    })
    void shouldRefuseOpenCommentChangesBeforeChangingTheDatabase(
            boolean current, String kind, String operation, boolean started) throws Exception {
        var database = startAtBaseline();
        var owner = PostgreSQLTestContainer.asOwner(database);
        if (current) {
            PostgreSQLTestContainer.migrateDatabase(owner, "prod");
            // Leave this change set pending while keeping the current action layout.
            PracticeMigrationFixture.execute(database, """
                    DELETE FROM databasechangelog WHERE id='1798467267633-1'
                    """);
        }
        insertOpenAction(database, kind, operation, started);
        var schema = PracticeMigrationFixture.column(database, SCHEMA);
        var changelog = PracticeMigrationFixture.column(database, CHANGELOG);
        var actions = PracticeMigrationFixture.column(database, ACTIONS);

        assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                .hasStackTraceContaining("Open comment edits and readbacks found (1)")
                .hasStackTraceContaining("Start the previous release");

        assertThat(PracticeMigrationFixture.column(database, SCHEMA)).isEqualTo(schema);
        assertThat(PracticeMigrationFixture.column(database, CHANGELOG)).isEqualTo(changelog);
        assertThat(PracticeMigrationFixture.column(database, ACTIONS)).isEqualTo(actions);
    }

    @ParameterizedTest
    @CsvSource({"EDIT", "READBACK"})
    void shouldNotStopALaterUpdateOnceTheChangeSetHasRun(String operation) throws Exception {
        var database = startAtBaseline();
        var owner = PostgreSQLTestContainer.asOwner(database);
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        insertOpenAction(database, "WORK_COMMENT", operation, false);
        var actions = PracticeMigrationFixture.column(database, ACTIONS);
        assertThat(actions).hasSize(1);

        // Liquibase can skip the preconditions when no change set is pending.
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/later-update.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            assertThat(liquibase.listUnrunChangeSets(new Contexts("prod"), new LabelExpression()))
                    .extracting(ChangeSet::getId)
                    .containsExactly("later-update");
            liquibase.update(new Contexts("prod"));
        }

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT id FROM databasechangelog WHERE id='later-update'"))
                .containsExactly("later-update");
        assertThat(PracticeMigrationFixture.column(database, ACTIONS)).isEqualTo(actions);
    }

    @Test
    void shouldKeepEarlierEditsAndTheirRemovalAfterTheUpgrade() throws Exception {
        var database = startAtBaseline();
        var owner = PostgreSQLTestContainer.asOwner(database);
        try (var seed = Objects.requireNonNull(
                getClass().getResourceAsStream("/db/cutover-seeds/comment-placements.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(seed.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(database, """
                INSERT INTO account (id,display_name) VALUES (984100,'Earlier feedback developer');
                SET session_replication_role = replica;
                UPDATE feedback SET state=CASE right(id::text,1)
                        WHEN '2' THEN 'UNCONFIRMED' WHEN '3' THEN 'FAILED' ELSE state END,
                    stop_reason=CASE WHEN right(id::text,1)='2' THEN 'DELIVERY_UNCONFIRMED' END,
                    delivered_at=CASE WHEN right(id::text,1) NOT IN ('2','3') THEN delivered_at END,
                    composition=jsonb_build_object('editOf','00000000-0000-0000-0000-000000984101'),
                    replaces_id='00000000-0000-0000-0000-000000984101', item_id=984101
                 WHERE workspace_id=984100 AND right(id::text,1) IN ('2','3','4');
                UPDATE feedback_copy SET state='FAILED', posted_at=NULL, external_ref=NULL,
                    readback=CASE WHEN right(id::text,1)='2' THEN 'UNKNOWN' ELSE 'ABSENT' END,
                    stop_reason=CASE WHEN right(id::text,1)='2' THEN 'DELIVERY_UNCONFIRMED' END
                 WHERE workspace_id=984100 AND right(id::text,1) IN ('2','3');
                UPDATE feedback SET composition=jsonb_build_object('restoreProvisional',jsonb_build_object(
                    '00000000-0000-0000-0000-000000984115',jsonb_build_object(
                        'nativeRef','provider:5','key','work:v1:123:summary','marker','observed-marker')))
                 WHERE id='00000000-0000-0000-0000-000000984105';
                UPDATE feedback_copy SET stop_reason=NULL
                 WHERE id='00000000-0000-0000-0000-000000984115';
                UPDATE feedback_copy SET external_ref='provider:1'
                 WHERE id='00000000-0000-0000-0000-000000984114';
                RESET session_replication_role;

                INSERT INTO agent_action (id,workspace_id,kind,state,lane_key,idempotency_key,delivery_key,
                    max_attempts,created_at,updated_at,next_attempt_at,ended_at,stop_reason)
                SELECT gen_random_uuid(),984100,'EDIT_FEEDBACK',action.state,'work-target:earlier:'||action.part,
                    'feedback:00000000-0000-0000-0000-00000098410'||action.part||':1:EDIT',
                    'v0:test:ended-edit:'||action.part,3,now(),now(),now(),now(),action.reason
                  FROM (VALUES (2,'UNCERTAIN','WRITE_UNCONFIRMED'),(3,'FAILED','REJECTED'),(4,'DONE','COMPLETED'))
                       action(part,state,reason);

                INSERT INTO agent_action
                SELECT a.* FROM jsonb_populate_record(NULL::agent_action,jsonb_build_object(
                    'id',gen_random_uuid(),'workspace_id',984100,'kind','RETRACT_FEEDBACK','state','ADMITTED',
                    'lane_key','feedback:00000000-0000-0000-0000-000000984104',
                    'idempotency_key','feedback:00000000-0000-0000-0000-000000984104:2:RETRACT',
                    'delivery_key','v0:test:removal-after-edit',
                    'payload',jsonb_build_object('feedbackId','00000000-0000-0000-0000-000000984104'),
                    'max_attempts',3,'attempts',0,'lease_epoch',0,'checks',0,
                    'created_at',now(),'updated_at',now(),'next_attempt_at',now())) a;
                """);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT right(f.id::text,1)||' '||f.state||' '||COALESCE(f.stop_reason,'-')||' '
                    ||COALESCE(c.external_ref,'-')||' '||c.wanted
                FROM feedback f JOIN comment_placement c ON c.workspace_id=f.workspace_id AND c.owner_id=f.id
                WHERE f.workspace_id=984100 AND right(f.id::text,1) BETWEEN '2' AND '5'
                ORDER BY f.id
                """))
                .containsExactly(
                        "2 UNCONFIRMED DELIVERY_UNCONFIRMED - GONE",
                        "3 FAILED - - PRESENT",
                        "4 DELIVERED - provider:1 GONE",
                        "5 DELIVERED - provider:5 PRESENT");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT composition->>'adopted' FROM feedback WHERE id='00000000-0000-0000-0000-000000984105'
                """)).containsExactly("true");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT operation||' '||state FROM agent_action WHERE delivery_key='v0:test:removal-after-edit'
                """)).containsExactly("RETRACT ADMITTED");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT idempotency_key FROM agent_action
                WHERE workspace_id=984100 AND ended_at IS NULL AND operation IN ('POST','EDIT','READBACK')
                """)).isEmpty();
    }

    @Test
    void shouldAllowAnEmptyDatabaseAndASecondStart() throws Exception {
        String name = "queued_edits_empty_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        var changelog = PracticeMigrationFixture.column(database, CHANGELOG);
        assertThat(changelog).isNotEmpty();

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        assertThat(PracticeMigrationFixture.column(database, CHANGELOG)).isEqualTo(changelog);
    }

    private static void insertOpenAction(TestDatabase database, String kind, String operation, boolean started)
            throws Exception {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id,slug,display_name,account_login,account_type,status)
                VALUES (984100,'pending-edits','Pending edits','pending-edits','ORG','ACTIVE');
                INSERT INTO agent_action
                SELECT a.* FROM jsonb_populate_record(NULL::agent_action,jsonb_build_object(
                    'id',gen_random_uuid(),'workspace_id',984100,'kind','%1$s','operation','%2$s',
                    'state',CASE WHEN %3$s THEN 'EXECUTING' ELSE 'ADMITTED' END,
                    'lane_key','work-target:pending','idempotency_key','feedback:pending:1:%2$s',
                    'delivery_key','v0:test:open-comment','payload','{}'::jsonb,
                    'max_attempts',3,'attempts',CASE WHEN %3$s THEN 1 ELSE 0 END,
                    'lease_epoch',CASE WHEN %3$s THEN 1 ELSE 0 END,'checks',0,
                    'leased_until',CASE WHEN %3$s THEN now()+interval '1 minute' END,
                    'write_started_at',CASE WHEN %3$s THEN now() END,
                    'created_at',now(),'updated_at',now(),'next_attempt_at',now(),
                    'wanted','PRESENT','wanted_revision',1,'seen',CASE WHEN %3$s THEN 'UNKNOWN' ELSE 'NOTHING' END)) a;
                """.formatted(kind, operation, started));
    }

    private static TestDatabase startAtBaseline() throws Exception {
        String name = "queued_edits_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
        }
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return database;
    }
}
