package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class QueuedFeedbackEditsMigrationTest {

    @Test
    void shouldEndWaitingEditsAndKeepEarlierActions() throws Exception {
        String changelog = "-refactor-no-queued-edits.xml";
        String name = "queued_edits_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", changelog);
        try (var seed =
                Objects.requireNonNull(getClass().getResourceAsStream("/db/cutover-seeds/wanted-and-seen.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(seed.readAllBytes(), StandardCharsets.UTF_8));
        }
        try (var seed = Objects.requireNonNull(
                getClass().getResourceAsStream("/db/cutover-seeds/comment-placements.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(seed.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = replica;
                UPDATE feedback SET state='READY', delivered_at=NULL, stop_reason=NULL,
                    composition=CASE WHEN item_id IN (984102,984104,984106)
                        THEN jsonb_build_object('editOf','00000000-0000-0000-0000-000000984106')
                        WHEN item_id=984103 THEN jsonb_build_object('editOf',id) ELSE '{}'::jsonb END
                 WHERE workspace_id=984100;
                UPDATE comment_placement c SET
                    state=fixture.state, seen=fixture.seen, readback=fixture.readback, stop_reason=NULL,
                    last_error=CASE WHEN fixture.state='PLANNED' THEN 'old error' END,
                    write_started_at=CASE WHEN fixture.started THEN now() END,
                    write_sent_at=NULL, posted_at=CASE WHEN fixture.state='POSTED' THEN now() END,
                    external_ref=CASE WHEN fixture.state='POSTED' THEN 'provider:'||fixture.part END,
                    edited_ref=NULL, edited_url=NULL, observed_marker=NULL, observed_key=NULL
                 FROM (VALUES (1,'PLANNED','NOTHING',NULL,false), (2,'POSTED','PRESENT',NULL,true),
                              (3,'WRITE_STARTED','UNKNOWN',NULL,true), (4,'WRITE_STARTED','UNKNOWN',NULL,true),
                              (5,'FAILED','NOTHING','ABSENT',true), (6,'POSTED','PRESENT',NULL,true))
                      AS fixture(part,state,seen,readback,started)
                 WHERE c.workspace_id=984100 AND right(c.copy_id::text,1)=fixture.part::text;
                INSERT INTO feedback
                SELECT revision.* FROM feedback f
                CROSS JOIN LATERAL jsonb_populate_record(NULL::feedback, to_jsonb(f) || jsonb_build_object(
                    'id','00000000-0000-0000-0000-000000984107',
                    'composition',jsonb_build_object('editOf','00000000-0000-0000-0000-000000984104'))) revision
                WHERE f.workspace_id=984100 AND right(f.id::text,1)='4';
                INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                VALUES ('00000000-0000-0000-0000-000000984117',984100,'00000000-0000-0000-0000-000000984107','SUMMARY',0);
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at)
                VALUES ('00000000-0000-0000-0000-000000984117',984100,'00000000-0000-0000-0000-000000984107',
                    'PRESENT','UNKNOWN','WRITE_STARTED',now());
                INSERT INTO agent_action (id,workspace_id,kind,operation,lane_key,idempotency_key,delivery_key,
                   state,payload,max_attempts,next_attempt_at,created_at,updated_at,wanted,wanted_revision,seen,
                   attempts,lease_epoch,leased_until,write_started_at)
                SELECT gen_random_uuid(),984100,'WORK_COMMENT',example.operation,'work-target:fixture:'||example.part,
                    'feedback:00000000-0000-0000-0000-00000098410'||example.part||':1:'||example.operation,
                    'v0:queued-edit-test:'||example.part,
                    CASE WHEN example.part=7 THEN 'EXECUTING' ELSE 'ADMITTED' END,'{}'::jsonb,8,now(),now(),now(),'PRESENT',1,
                    CASE WHEN example.part=7 THEN 'UNKNOWN' ELSE 'NOTHING' END,
                    CASE WHEN example.part=7 THEN 1 ELSE 0 END,CASE WHEN example.part=7 THEN 1 ELSE 0 END,
                    CASE WHEN example.part=7 THEN now()+interval '1 minute' END,
                    CASE WHEN example.part=7 THEN now() END
                  FROM (VALUES (1,'EDIT'),(2,'EDIT'),(3,'READBACK'),(5,'EDIT'),(7,'EDIT')) AS example(part,operation);
                RESET session_replication_role;
                """);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT current_user::text||' '||has_database_privilege(current_user,current_database(),'TEMPORARY')
                """)).containsExactly("hephaestus_owner false");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT (to_regclass('public.retired_feedback_edits') IS NULL)::text
                """)).containsExactly("true");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT state||' '||seen||' '||(leased_until IS NULL)||' '||(write_started_at IS NOT NULL)
                FROM agent_action WHERE workspace_id=984100 AND delivery_key='v0:queued-edit-test:7'
                """)).containsExactly("CANCELLED UNKNOWN true true");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT split_part(idempotency_key, ':', 3)||' '||state||' '||seen
                FROM agent_action
                WHERE workspace_id=983100 AND kind='WORK_COMMENT' AND operation='EDIT'
                  AND split_part(idempotency_key, ':', 3) IN ('ADMITTED','EXECUTING','DONE')
                ORDER BY 1
                """))
                .containsExactly(
                        "ADMITTED CANCELLED NOTHING",
                        "DONE DONE PRESENT",
                        "DONE DONE PRESENT",
                        "EXECUTING CANCELLED NOTHING",
                        "EXECUTING CANCELLED UNKNOWN");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT operation FROM agent_action
                WHERE workspace_id=983100 AND kind='WORK_COMMENT' AND ended_at IS NULL
                GROUP BY operation ORDER BY operation
                """)).containsExactly("POST", "RETRACT");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT right(id::text,1)||' '||state||' '||COALESCE(stop_reason,'-')||' '||(delivered_at IS NOT NULL)
                FROM feedback WHERE workspace_id=984100 ORDER BY id
                """))
                .containsExactly(
                        "1 WITHHELD LINEAGE_CLOSED false",
                        "2 DELIVERED - true",
                        "3 UNCONFIRMED DELIVERY_UNCONFIRMED false",
                        "4 UNCONFIRMED DELIVERY_UNCONFIRMED false",
                        "5 WITHHELD LINEAGE_CLOSED false",
                        "6 READY - false",
                        "7 UNCONFIRMED DELIVERY_UNCONFIRMED false");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT right(copy_id::text,1)||' '||state||' '||COALESCE(stop_reason,'-')||' '||COALESCE(last_error,'-')
                    ||' '||COALESCE(edited_ref,'-')
                FROM comment_placement WHERE workspace_id=984100 AND right(copy_id::text,1) IN ('1','3','4','7') ORDER BY copy_id
                """))
                .containsExactly(
                        "1 WITHHELD - - -",
                        "3 FAILED DELIVERY_UNCONFIRMED - -",
                        "4 FAILED DELIVERY_UNCONFIRMED - provider:6",
                        "7 FAILED DELIVERY_UNCONFIRMED - provider:6");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT f.id::text FROM feedback f WHERE f.workspace_id=984100 AND f.state='READY'
                  AND NOT EXISTS (SELECT FROM agent_action a WHERE a.workspace_id=f.workspace_id AND a.ended_at IS NULL
                      AND starts_with(a.idempotency_key,'feedback:'||f.id||':'))
                """)).isEmpty();
    }
}
