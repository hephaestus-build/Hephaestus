package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class FeedbackWorkflowMigrationTest {
    private static final String CHANGELOG = "-feat-feedback-workflow.xml";

    @Test
    void shouldKeepFeedbackAndReceiptsWhileRetiringTheComposer() throws Exception {
        String databaseName =
                "feedback_workflow_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        NativePracticeFixture.seedFeedbackParent(database);
        NativePracticeFixture.seed(database, "feedback-workflow-cutover.sql");
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        // Publish after the request admission's deferred expiration runs at commit.
        PracticeMigrationFixture.execute(owner, """
                UPDATE review SET feedback_producer='MENTOR' WHERE id='00000000-0000-0000-0000-000000978063';
                WITH fence AS MATERIALIZED (
                    SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('978003') & 63)
                )
                INSERT INTO account_export(account_id,status,completed_at,expires_at,payload)
                SELECT 978003,'READY',now(),now()+interval '1 day',decode('01','hex') FROM fence
                """);
        String export = "SELECT status || '|' || encode(payload,'hex') FROM account_export WHERE account_id=978003";
        assertThat(PracticeMigrationFixture.column(owner, export)).containsExactly("READY|01");

        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT NOT (rolsuper OR rolbypassrls) AND NOT has_database_privilege(current_database(), 'TEMP')
                FROM pg_roles WHERE rolname='hephaestus_owner' AND rolname=current_user
                """)).containsExactly("t");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws('|',state,
                    jsonb_exists_all(CAST(selections_json AS jsonb), ARRAY['review_composition_basis','composer_transcript_part']),
                    jsonb_exists_all(CAST(counts_json AS jsonb), ARRAY['review_composition_basis','composer_transcript_part']),
                    jsonb_exists_all(CAST(completed_json AS jsonb), ARRAY['review_composition_basis','composer_transcript_part']),
                    jsonb_exists(CAST(selections_json AS jsonb), 'review_step'),
                    jsonb_exists(CAST(counts_json AS jsonb), 'review_step'),
                    jsonb_exists(CAST(completed_json AS jsonb), 'review_step'))
                FROM person_data_request
                WHERE id BETWEEN '00000000-0000-0000-0000-000000978094' AND '00000000-0000-0000-0000-000000978097'
                ORDER BY id
                """))
                .containsExactly(
                        "PREVIEW|f|f|f|t|t|t", "ERASING|f|f|f|t|t|t", "FAILED|f|f|f|t|t|t", "COMPLETE|t|t|t|t|t|t");
        assertThat(PracticeMigrationFixture.column(owner, export)).containsExactly("READY|01");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT tgenabled FROM pg_trigger WHERE tgname='trg_person_data_request_reselected_exports'
                """)).containsExactly("O");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT column_default IS NULL FROM information_schema.columns
                WHERE table_schema='public' AND table_name='review' AND column_name='feedback_producer'
                """)).containsExactly("t");
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT column_name FROM information_schema.columns WHERE table_schema='public' AND table_name='review_job'
                  AND column_name IN ('feedback_producer','feedback_producer_reason')
                """)).isEmpty();

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT concat_ws('|', r.feedback_writing, j.status, j.processing_status, a.kind, a.state, a.stop_reason)
                FROM review_job j JOIN review r ON (r.id,r.workspace_id)=(j.review_id,j.workspace_id)
                JOIN agent_run a ON (a.id,a.workspace_id)=(j.run_id,j.workspace_id)
                WHERE j.id BETWEEN '00000000-0000-0000-0000-000000978071' AND '00000000-0000-0000-0000-000000978074'
                ORDER BY j.id
                """))
                .containsExactly(
                        "WRITTEN|COMPLETED|PENDING|REVIEW|ENDED|CANCELLED",
                        "FAILED|COMPLETED|PENDING|REVIEW|ENDED|CANCELLED",
                        "WRITTEN|COMPLETED|PENDING|REVIEW|ENDED|COMPLETED",
                        "NOTHING_TO_SAY|COMPLETED|PENDING|REVIEW|ENDED|COMPLETED");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT concat_ws('|',call_state,measurement_verification,pricing_state,unreported_calls,cost_usd)
                FROM llm_usage_event WHERE id='00000000-0000-0000-0000-000000978075'
                """)).containsExactly("SETTLED|UNVERIFIABLE|UNPRICED|1");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT concat_ws('|',f.body,f.state,coalesce(f.delivered_at::text,'unread')) FROM feedback f
                WHERE f.id IN ('00000000-0000-0000-0000-000000978081','00000000-0000-0000-0000-000000978082')
                ORDER BY f.id
                """))
                .containsExactly("Unread card|READY|unread", "Comment waiting for its send|READY|unread");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT concat_ws('|',p.external_ref,f.state,s.result_id,m.kind)
                FROM comment_placement p JOIN feedback f ON (f.id,f.workspace_id)=(p.owner_id,p.workspace_id)
                JOIN text_source s ON (s.feedback_id,s.workspace_id)=(f.id,f.workspace_id)
                JOIN result_mark m ON (m.result_id,m.workspace_id)=(s.result_id,s.workspace_id)
                WHERE p.copy_id='00000000-0000-0000-0000-000000978042'
                """))
                .containsExactly("provider:native|DELIVERED|00000000-0000-0000-0000-000000978021|INCORRECT");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT concat_ws('|',f.body,f.state,c.chat_state,c.chat_readback,c.chat_last_error,c.conversation_entry_id)
                FROM feedback f LEFT JOIN feedback_copy c ON (c.feedback_id,c.workspace_id)=(f.id,f.workspace_id)
                WHERE f.workspace_id=978001 AND f.destination='CONVERSATION' ORDER BY f.id
                """))
                .containsExactly(
                        "Earlier link|REPLACED",
                        "Delivered draft|DELIVERED|POSTED|00000000-0000-0000-0000-000000978052",
                        "Interrupted write|UNCONFIRMED|WRITE_STARTED|UNKNOWN|The upgrade left this write unconfirmed.");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT work_feedback_at='2026-01-01T00:01:00Z'::timestamptz AND feedback_writing IS NULL
                    AND feedback_producer='MENTOR'
                FROM review WHERE id='00000000-0000-0000-0000-000000978063'
                """)).containsExactly("t");
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT relname::text FROM pg_class WHERE relname IN ('composer_transcript_part','review_composition_basis','composition_record')
                UNION ALL SELECT proname::text FROM pg_proc WHERE proname IN ('review_composition_times','review_composition_basis_sizes')
                """)).isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, """
                SELECT concat_ws('|', prior.body, source.result_id,
                    public.conversation_receipt_words(f.workspace_id, f.id, c.conversation_entry_id, c.conversation_turn_id))
                FROM feedback f JOIN feedback prior ON (prior.id,prior.workspace_id)=(f.replaces_id,f.workspace_id)
                JOIN text_source source ON (source.feedback_id,source.workspace_id)=(f.id,f.workspace_id)
                JOIN feedback_copy c ON (c.feedback_id,c.workspace_id)=(f.id,f.workspace_id)
                WHERE f.id='00000000-0000-0000-0000-000000978084'
                """))
                .containsExactly("Earlier link|00000000-0000-0000-0000-000000978021|Actual shown words.");

        var application = PostgreSQLTestContainer.asApplication(database);
        String firstRead = """
                UPDATE feedback SET state='DELIVERED', delivered_at=now()
                WHERE workspace_id=978001 AND person_account_id=978003 AND destination='PRACTICE_PAGE'
                  AND id='00000000-0000-0000-0000-000000978081' AND state='READY' AND delivered_at IS NULL
                RETURNING state
                """;
        assertThat(PracticeMigrationFixture.column(application, firstRead)).containsExactly("DELIVERED");
        assertThat(PracticeMigrationFixture.column(application, firstRead)).isEmpty();

        // The eraser selects the stored text by its result basis and the posted comment by its copy id.
        PracticeMigrationFixture.execute(application, """
                BEGIN;
                SET LOCAL hephaestus.owner_workspace='978001';
                DELETE FROM comment_placement WHERE workspace_id=978001 AND copy_id='00000000-0000-0000-0000-000000978042';
                DELETE FROM feedback f WHERE f.workspace_id=978001 AND f.id='00000000-0000-0000-0000-000000978041'
                  AND EXISTS (SELECT FROM text_source b WHERE (b.feedback_id,b.workspace_id)=(f.id,f.workspace_id)
                    AND b.result_id='00000000-0000-0000-0000-000000978021');
                COMMIT;
                """);
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT id::text FROM feedback WHERE id='00000000-0000-0000-0000-000000978041'
                UNION ALL SELECT copy_id::text FROM comment_placement WHERE copy_id='00000000-0000-0000-0000-000000978042'
                UNION ALL SELECT feedback_id::text FROM text_source WHERE feedback_id='00000000-0000-0000-0000-000000978041'
                """)).isEmpty();
    }
}
