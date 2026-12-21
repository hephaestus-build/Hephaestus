package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.RETIRE_COMPOSER;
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

@Tag("database")
class RetireComposerMigrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"dev", "prod"})
    void shouldWaitForReadbackThenEndOpenRunsAndKeepTheirHistory(String context) throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("retire_composer_" + context + "_"
                + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, context, RETIRE_COMPOSER);
        var review = UUID.randomUUID();
        var run = UUID.randomUUID();
        var queued = UUID.randomUUID();
        var feedback = UUID.randomUUID();
        var copy = UUID.randomUUID();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES (981711,'composer','Composer','composer','ORG','ACTIVE');
                INSERT INTO item(id,workspace_id,kind,source_id)
                VALUES (981712,981711,'test.item',981712);
                INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,ordered_at,version_kind,
                    audience,feedback_producer)
                VALUES ('%1$s',981711,981712,'ITEM','test:1','REQUEST',now(),'ITEM_REVISION','PERSONAL','LEGACY');
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,lease_epoch,started_at,leased_until)
                VALUES ('%2$s',981711,'REVIEW_COMPOSE','BATCH','review:%1$s','LEASED',1,now(),now()+interval '1 hour'),
                       ('%3$s',981711,'REVIEW_COMPOSE','BATCH','review:%3$s','QUEUED',0,NULL,NULL);
                INSERT INTO review_job(id,workspace_id,review_id,run_id,submitted_at,status,started_at,trace_id,input,
                    config_snapshot,feedback_producer,feedback_producer_reason)
                VALUES (gen_random_uuid(),981711,'%1$s','%2$s',now(),'RUNNING',now(),repeat('f',32),'{}','{}',
                    'LEGACY','GATE_CLOSED');
                INSERT INTO account(id,display_name) VALUES (981713,'Developer');
                INSERT INTO membership(workspace_id,account_id) VALUES (981711,981713);
                INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state)
                VALUES ('%4$s',981711,'%1$s',981712,981713,'ON_WORK','UNCONFIRMED');
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,
                    write_started_at,readback)
                VALUES ('%5$s',981711,'%4$s','SUMMARY',0,'WRITE_STARTED','key','marker',now(),'UNKNOWN');
                """.formatted(review, run, queued, feedback, copy));
        String runs = "SELECT state || ':' || coalesce(stop_reason,'') FROM agent_run WHERE id IN ('" + run + "','"
                + queued + "') ORDER BY state";
        String pin = "SELECT feedback_producer FROM review WHERE id='" + review + "'";
        var endedEvent = "de.tum.cit.aet.hephaestus.reviews.job.CompositionAttemptEnded";
        var readbackEvent = "de.tum.cit.aet.hephaestus.delivery.spi.FeedbackReadbackObservedEvent";
        var endedListener = "de.tum.cit.aet.hephaestus.mentor.job.CompositionInputsRelease.ended(" + endedEvent + ")";
        var repairListener = "de.tum.cit.aet.hephaestus.mentor.job.FeedbackRepairWake.observed(" + readbackEvent + ")";
        var payload = "{\"jobId\":\"" + run + "\"}";
        PracticeMigrationFixture.execute(
                database, """
                INSERT INTO event_publication
                    (id, event_type, listener_id, serialized_event, publication_date, completion_date, status, completion_attempts)
                SELECT gen_random_uuid(), event, listener, '%5$s', now(),
                    CASE WHEN status = 'COMPLETED' THEN now() END, status, 1
                FROM (VALUES ('%1$s','%3$s','FAILED'), ('%2$s','%4$s','PUBLISHED'),
                             ('%1$s','%3$s','COMPLETED'), ('another.listener','%4$s','FAILED'),
                             ('%2$s','another.event','FAILED')) AS seed(listener,event,status)
                """.formatted(endedListener, repairListener, endedEvent, readbackEvent, payload));
        String publications = """
                SELECT listener_id || ':' || status FROM event_publication WHERE serialized_event='%s'
                """.formatted(payload);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, context, RETIRE_COMPOSER))
                    .hasStackTraceContaining("still needs readback");
            assertThat(PracticeMigrationFixture.column(database, runs)).containsExactly("LEASED:", "QUEUED:");
            assertThat(PracticeMigrationFixture.column(database, pin)).containsExactly("LEGACY");
            assertThat(PracticeMigrationFixture.column(database, publications)).hasSize(5);
            PracticeMigrationFixture.execute(
                    database, "UPDATE feedback_copy SET state='FAILED',readback='ABSENT' WHERE id='" + copy + "'");
            PracticeMigrationFixture.upgradeOnly(liquibase, context, RETIRE_COMPOSER);
        }
        assertThat(PracticeMigrationFixture.column(database, runs))
                .containsExactly("ENDED:ENDED_BY_UPGRADE", "ENDED:ENDED_BY_UPGRADE");
        assertThat(PracticeMigrationFixture.column(database, pin)).containsExactly("OBSERVATIONS");
        assertThat(PracticeMigrationFixture.column(database, publications))
                .containsExactlyInAnyOrder(
                        endedListener + ":COMPLETED", "another.listener:FAILED", repairListener + ":FAILED");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT status || ':' || feedback_producer || ':' || feedback_producer_reason || ':' || (output->>'outcome')
                FROM review_job WHERE run_id='%s'
                """.formatted(run)))
                .containsExactly("FAILED:OBSERVATIONS:PINNED_BEFORE_MENTOR:COMPOSITION_UNCONFIRMED");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT readback FROM feedback_copy WHERE id='" + copy + "'"))
                .containsExactly("ABSENT");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT column_name FROM information_schema.columns
                WHERE table_schema='public' AND table_name='work_place_handoff' AND column_name='producer'
                """)).isEmpty();
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key)
                VALUES (gen_random_uuid(),981711,'REVIEW_COMPOSE','BATCH','review:new')
                """))
                .hasStackTraceContaining("ck_agent_run_composer_ended");
        for (String table : new String[] {"review", "review_job"}) {
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE " + table + " SET feedback_producer='LEGACY' WHERE workspace_id=981711"))
                    .hasStackTraceContaining("ck_" + table + "_feedback_producer");
        }
    }
}
