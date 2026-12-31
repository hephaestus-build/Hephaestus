package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.practices.version.RepositoryPracticeRemovalCounts;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Stored reviews of whole repositories go with everything that hangs on them. The reviews of items stay. */
@Tag("database")
class RepositoryReviewRemovalMigrationTest {
    @Test
    void shouldDeleteStoredRepositoryReviewsAndKeepTheReviewsOfItems() throws Exception {
        String name = "repository_review_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-feat-runtime.xml");
        execute(owner, seed("seed"));
        // No connection reads this repository, so an earlier change set of the upgrade ended its items.
        execute(owner, "UPDATE item SET removed_at=now() WHERE workspace_id=974450");
        execute(owner, """
            WITH pin AS (
                SELECT '[{"slot":"review","kind":"CHAT","model":{"options":{"practiceModelCalls":36,"practiceOutputTokens":48000}}}]'::jsonb AS models
            )
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,about,method)
            SELECT '00000000-0000-4000-8000-000000974462',974450,974453,974454,'DONE','ITEM','AUTHOR',
                jsonb_build_object('epoch',1,'modelDigest',review_model_digest(models),'models',models) FROM pin;
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version,state)
            SELECT id,workspace_id,974453,item_id,item_kind,item_version,'JUDGED'
            FROM review WHERE workspace_id=974450 AND kind='ITEM';
            INSERT INTO review_item_copied_identity(workspace_id,review_id,practice_id,item_id,provider_origin,provider_type,subject)
            SELECT workspace_id,review_id,practice_id,item_id,'https://github.com','GITHUB','author'
            FROM review_item WHERE workspace_id=974450 AND item_id=974452;
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,review_id,review_step_id,
                                        model_kind,started_at,occurred_at,run_id,lease_epoch,call_state,cost_bound_usd)
            SELECT gen_random_uuid(),j.workspace_id,'REVIEW','REVIEW_JOB',j.id,j.review_id,s.id,
                   'CHAT',now(),now(),j.run_id,1,'OPEN',0.001
            FROM review_step s JOIN review_job j ON j.id=s.job_id AND j.workspace_id=s.workspace_id
            WHERE s.workspace_id=974450;
            INSERT INTO person_evidence_copy (id,workspace_id,job_id,state,payload)
            SELECT gen_random_uuid(),workspace_id,id,'READY','{"sandboxId":"old-folder","identities":["old"]}'
            FROM review_job WHERE workspace_id=974450;
            INSERT INTO account (id, display_name, status) VALUES (974450, 'Reader', 'ACTIVE');
            INSERT INTO membership(workspace_id,account_id,role) VALUES(974450,974450,'MEMBER');
            INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,
                               person_account_id,outcome,summary,explanation,facts,recorded_at)
            SELECT '00000000-0000-4000-8000-000000974469',workspace_id,id,974453,974454,item_id,item_kind,item_version,
                   974450,'MET','The purpose is clear','The description gives the reason.','{}',now()
            FROM review WHERE workspace_id=974450 AND kind='ITEM';
            UPDATE review SET checks='{"MIGRATION":{}}' WHERE workspace_id=974450 AND kind='ITEM';
            INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body,delivered_at)
            SELECT gen_random_uuid(),workspace_id,id,974450,'PRACTICE_PAGE','DELIVERED','Helpful note',now()
            FROM review WHERE workspace_id=974450 AND kind='ITEM';
            INSERT INTO review_item_copied_identity(workspace_id,review_id,practice_id,item_id,provider_origin,provider_type,subject)
            SELECT workspace_id,review_id,practice_id,item_id,'https://github.com','GITHUB','former-reader'
            FROM review_item WHERE workspace_id=974450 AND item_id=974457;
            INSERT INTO calibration_capture (id, workspace_id, account_id, item_id, item_version, captured_at,
                                              expires_at, digest, dependencies)
            SELECT gen_random_uuid(), workspace_id, 974450, id, 'v1', now(), now() + interval '1 day', repeat('a',64),
                   jsonb_build_object('kind',kind,'identities','[]'::jsonb,'repositories','[]'::jsonb,
                                      'roles','[]'::jsonb,'writers','[]'::jsonb)
            FROM item WHERE id IN (974451,974452);
            INSERT INTO catalog_entry (entry_type, slug, kind, definition, base)
            SELECT 'PRACTICE',p.slug,p.kind,jsonb_build_object('definition',v.definition),
                   jsonb_build_object('definition',v.definition)
            FROM practice p JOIN practice_version v ON p.current_version_id=v.id WHERE p.workspace_id=974450;
            UPDATE practice p SET catalog_slug=c.slug, catalog_base=c.definition
            FROM catalog_entry c WHERE p.workspace_id=974450 AND p.slug=c.slug;
            """);

        // What a person wrote on a repository review stops the upgrade before its first change.
        execute(owner, """
            INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body,delivered_at)
            SELECT '00000000-0000-4000-8000-000000974471',workspace_id,id,974450,'PRACTICE_PAGE','DELIVERED','Note',now()
            FROM review WHERE workspace_id=974450 AND kind='SCAN';
            INSERT INTO result_mark(id,workspace_id,result_id,reason)
            VALUES('00000000-0000-4000-8000-000000974472',974450,'00000000-0000-4000-8000-000000974467','Not a problem');
            UPDATE calibration_capture SET note='Read this first',note_edited_at=now() WHERE item_id=974451;
            """);
        try (var logs = new LogCapture(RepositoryPracticeRemovalCounts.class)) {
            assertStops(
                    owner,
                    "other data needs them (calibration_capture: 1, feedback: 1, result_mark: 1). It deleted nothing.");
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
            execute(owner, """
                DELETE FROM feedback WHERE id='00000000-0000-4000-8000-000000974471';
                DELETE FROM result_mark WHERE id='00000000-0000-4000-8000-000000974472';
                UPDATE calibration_capture SET note=NULL,note_edited_at=NULL WHERE item_id=974451;
                INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,stop_reason,ended_at)
                VALUES('00000000-0000-4000-8000-000000974473',974450,'REVIEW','BATCH','review:974450','ENDED','COMPLETED',now());
                INSERT INTO review_job(id,review_id,workspace_id,status,processing_status,input,config_snapshot,trace_id,
                                       submitted_at,run_id,completed_at)
                VALUES('00000000-0000-4000-8000-000000974474','00000000-0000-4000-8000-000000974462',974450,'COMPLETED',
                       'DONE','{}','{}',repeat('e',32),now(),'00000000-0000-4000-8000-000000974473',now());
                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                SELECT gen_random_uuid(),974450,'00000000-0000-4000-8000-000000974474','READY',
                       jsonb_build_object('copiedJobs',jsonb_agg(gen_random_uuid())) FROM generate_series(1,210);
                UPDATE review_item SET job_id='00000000-0000-4000-8000-000000974474' WHERE item_id=974452;
                """);

            // The record of whose words a review copied fits into its row, or nothing changes.
            assertStops(owner, "limit: 8192). It changed nothing.");
            execute(owner, """
                UPDATE review_item SET job_id=NULL WHERE item_id=974452;
                DELETE FROM person_evidence_copy WHERE job_id='00000000-0000-4000-8000-000000974474';
                DELETE FROM review_job WHERE id='00000000-0000-4000-8000-000000974474';
                DELETE FROM agent_run WHERE id='00000000-0000-4000-8000-000000974473';
                """);

            PostgreSQLTestContainer.migrateDatabase(owner, "prod");

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .containsExactly("The upgrade deletes the practices that review only repositories or files: 1."
                            + " Written by an admin: 0. From the catalog and different from it: 0."
                            + " From the catalog and the same: 1.");
        }
        assertThat(column(owner, """
            SELECT c.subject FROM feedback_copied_identity c JOIN feedback f
                ON (f.workspace_id,f.id)=(c.workspace_id,c.feedback_id)
            WHERE f.workspace_id=974450 AND c.only_named
            """)).containsExactly("former-reader");
        assertThat(column(owner, """
            SELECT m.state FROM review_item m JOIN review_item_copied_identity c
            USING (workspace_id,review_id,practice_id,item_id)
            WHERE c.workspace_id=974450 AND c.subject='author' AND m.item_id=974452
            """)).containsExactly("JUDGED");
        assertThat(column(owner, """
            SELECT method #>> '{models,0,model,options,practiceOutputTokens}' FROM review_practice
            WHERE workspace_id=974450 AND NOT jsonb_path_exists(method, '$.models[*].model.options.practiceModelCalls')
            AND method->>'modelDigest'=review_model_digest(method->'models')
            """)).containsExactly("48000");
        assertThat(column(owner, """
            SELECT call_state FROM llm_usage_event WHERE workspace_id=974450 AND run_id IS NULL
                AND pricing_state='UNPRICED' AND cost_usd IS NULL AND measurement_verification='UNVERIFIABLE'
            """)).containsExactly("SETTLED");
        assertThat(column(owner, """
            SELECT state FROM person_evidence_copy
            WHERE workspace_id=974450 AND payload='{"sandboxId":"old-folder"}'::jsonb
            """)).containsExactly("ERASED");
        assertThat(column(owner, "SELECT item_id FROM calibration_capture WHERE workspace_id=974450"))
                .containsExactly("974452");
        assertThat(column(owner, """
            SELECT c.slug FROM catalog_entry c
            JOIN practice p ON p.workspace_id=974450 AND p.catalog_slug=c.slug
            JOIN practice_version v ON p.current_version_id=v.id
            WHERE p.catalog_base=c.definition AND c.base=c.definition AND c.definition->'definition'=v.definition
            """)).containsExactly("explain-why");
        assertThat(column(owner, "SELECT summary FROM result WHERE workspace_id=974450 AND outcome='MET'"))
                .containsExactly("The purpose is clear");
        assertThat(column(owner, "SELECT slug FROM catalog_entry WHERE slug='explain-repository'"))
                .isEmpty();
        execute(owner, seed("expect"));
        var bundled = Objects.requireNonNull(
                ScmCaptureFixtures.bundledPractices().get("merged-past-unresolved-review-threads"));
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var statement = connection.prepareStatement("""
                 INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                 VALUES(974470,974450,974453,2,CAST(? AS jsonb))
                 """)) {
            statement.setString(1, JsonMapper.builder().build().writeValueAsString(bundled.definition()));
            assertThat(statement.executeUpdate()).isOne();
        }
        assertThatThrownBy(() -> execute(owner, """
            INSERT INTO review (id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
            VALUES (gen_random_uuid(),974450,974451,'scm.repository','SCAN','v1','REQUEST',now(),'ITEM_REVISION','OPERATIONAL')
            """)).hasStackTraceContaining("ck_review_kind");
        assertThatThrownBy(() -> execute(owner, "UPDATE review_batch SET from_at=NULL WHERE workspace_id=974450"))
                .hasStackTraceContaining("null value in column \"from_at\"");
    }

    /** Each row belongs to work that stays and points at a row that goes, so the deletion would lose or orphan it. */
    @Test
    void shouldNameEachKindOfRowThatStillNeedsARepositoryReview() throws Exception {
        String name = "repository_review_needs_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-feat-runtime.xml");
        execute(owner, seed("seed"));
        // The replica role leaves out the foreign keys, so a row needs only the columns that the check reads.
        execute(database, """
            SET session_replication_role = replica;
            INSERT INTO text_source(workspace_id,source_kind,feedback_id,result_id,person_account_id,ordinal,practice_id,review_id,review_audience)
            VALUES(974450,'RESULT',gen_random_uuid(),'00000000-0000-4000-8000-000000974467',974450,0,974453,
                   '00000000-0000-4000-8000-000000974464','OPERATIONAL');
            INSERT INTO board_feedback(id,workspace_id,board_id,review_id,request_id,body,created_at)
            VALUES(gen_random_uuid(),974450,1,'00000000-0000-4000-8000-000000974464',gen_random_uuid(),'Invented',now());
            INSERT INTO conversation_turn(id,conversation_id,created_at,request_id,status,surface,workspace_id,run_id,account_id)
            VALUES(gen_random_uuid(),gen_random_uuid(),now(),'invented','DONE','APP',974450,'00000000-0000-4000-8000-000000974466',974450);
            INSERT INTO item(id,workspace_id,kind,source_id,parent_id) VALUES(974480,974450,'scm.issue',974480,974457);
            INSERT INTO review_batch(id,workspace_id,kind,from_at,to_at,status,pause_reason,origin,schedule_id)
            VALUES(gen_random_uuid(),974450,'scm.pull_request',now()-interval '1 day',now(),'PAUSED','BUDGET_EXHAUSTED','SCHEDULE',
                   '00000000-0000-4000-8000-000000974458');
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience,batch_id)
            VALUES('00000000-0000-4000-8000-000000974481',974450,974452,'scm.pull_request','ITEM','v2','BACKFILL',now(),
                   'ITEM_REVISION','PERSONAL','00000000-0000-4000-8000-000000974459');
            INSERT INTO review_job(id,review_id,workspace_id,status,processing_status,input,config_snapshot,trace_id,submitted_at,run_id,handed_off_run_id,completed_at)
            VALUES(gen_random_uuid(),'00000000-0000-4000-8000-000000974481',974450,'COMPLETED','DONE','{}','{}',repeat('d',32),now(),
                   gen_random_uuid(),'00000000-0000-4000-8000-000000974466',now());
            INSERT INTO review_practice(review_id,workspace_id,practice_id,status,level)
            VALUES('00000000-0000-4000-8000-000000974481',974450,974455,'DONE','ITEM');
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version,state)
            VALUES('00000000-0000-4000-8000-000000974481',974450,974455,974452,'scm.pull_request','v2','JUDGED');
            INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,outcome,summary,facts,recorded_at)
            VALUES('00000000-0000-4000-8000-000000974482',974450,'00000000-0000-4000-8000-000000974481',974455,974456,974452,
                   'scm.pull_request','v2','MET','Invented','{}',now());
            INSERT INTO problem_lineage(id,prior_result_id,recorded_at,result_id,comparison,workspace_id,problem_id)
            VALUES(gen_random_uuid(),'00000000-0000-4000-8000-000000974467',now(),'00000000-0000-4000-8000-000000974482','NEW',
                   974450,gen_random_uuid());
            RESET session_replication_role;
            """);
        assertStops(
                owner,
                "other data needs them (board_feedback: 1, conversation_turn: 1, item: 1, problem_lineage: 1, result: 1,"
                        + " review: 1, review_batch: 1, review_item: 1, review_job: 1, review_practice: 1, text_source: 1)."
                        + " It deleted nothing.");
    }

    @Test
    void shouldStopWhenAReviewOfAnItemEndedForAReasonThatGoes() throws Exception {
        String name = "repository_review_reason_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-feat-runtime.xml");
        execute(owner, seed("seed"));
        // The guard keeps the end of a review, so the replica role writes this one.
        execute(database, """
            SET session_replication_role = replica;
            UPDATE review SET status='FAILED',stop_reason='USAGE_UNVERIFIABLE' WHERE id='00000000-0000-4000-8000-000000974462';
            RESET session_replication_role;
            """);
        assertStops(owner, "(USAGE_UNVERIFIABLE: 1). It changed nothing.");
    }

    private static void assertStops(PostgreSQLTestContainer.TestDatabase owner, String reason) {
        assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                .hasStackTraceContaining(reason);
        assertThat(column(owner, "SELECT id FROM databasechangelog WHERE id LIKE '1798604671463-%'"))
                .isEmpty();
    }

    private static String seed(String part) throws Exception {
        try (var input = Objects.requireNonNull(RepositoryReviewRemovalMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/remove-repository-review." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
