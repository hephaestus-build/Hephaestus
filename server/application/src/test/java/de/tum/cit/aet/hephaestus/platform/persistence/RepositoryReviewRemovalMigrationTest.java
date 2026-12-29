package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureFixtures;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.cfg.Configuration;
import org.hibernate.type.format.jackson.Jackson3JsonFormatMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class RepositoryReviewRemovalMigrationTest {
    @Test
    void shouldStopBeforeLosingACommentOrAnAnswerOnUnexpectedFeedback() throws Exception {
        String name = "repository_feedback_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-remove-repository-review.xml");
        execute(owner, seed("seed"));
        execute(owner, """
            INSERT INTO account(id,display_name,status) VALUES(974450,'Reader','ACTIVE');
            INSERT INTO membership(workspace_id,account_id,role) VALUES(974450,974450,'MEMBER');
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,delivered_at)
            SELECT gen_random_uuid(),workspace_id,id,item_id,item_kind,974450,'ON_WORK','DELIVERED','Explain the purpose.',now()
            FROM review WHERE workspace_id=974450 AND kind='SCAN';
            INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position)
            SELECT gen_random_uuid(),workspace_id,id,'SUMMARY',0 FROM feedback WHERE workspace_id=974450;
            INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,external_ref,posted_at)
            SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT','POSTED','provider:example',now()
            FROM feedback_copy WHERE workspace_id=974450;
            INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment)
            SELECT gen_random_uuid(),workspace_id,id,'ADDRESSED','I added the purpose.'
            FROM feedback WHERE workspace_id=974450;
            """);

        assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                .hasStackTraceContaining("A repository review has feedback");
        assertThat(column(owner, """
            SELECT p.external_ref FROM comment_placement p
            JOIN feedback_response a ON (a.workspace_id,a.feedback_id)=(p.workspace_id,p.owner_id)
            WHERE p.workspace_id=974450 AND a.comment='I added the purpose.'
            """)).containsExactly("provider:example");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepItemReviewsAndTheirPracticesWhenRemovingRepositoryReviews(boolean oldSchema) throws Exception {
        String name = "repository_review_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        if (oldSchema) PracticeMigrationFixture.upgradeBefore(owner, "prod", "-remove-repository-review.xml");
        else PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        execute(owner, seed("seed"));
        if (oldSchema) {
            execute(owner, """
                WITH pin AS (
                    SELECT '[{"slot":"review","kind":"CHAT","model":{"options":{"practiceModelCalls":36,"practiceOutputTokens":48000}}}]'::jsonb AS models
                )
                INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,method)
                SELECT '00000000-0000-4000-8000-000000974462',974450,974453,974454,'DONE','ITEM',
                    jsonb_build_object('epoch',1,'modelDigest',review_model_digest(models),'models',models) FROM pin;
                INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version,state,reason)
                SELECT id,workspace_id,974453,item_id,item_kind,item_version,'WITHHELD','EARLIER_RESULT'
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
        }

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        if (oldSchema) {
            assertThat(column(owner, """
                SELECT c.subject FROM feedback_copied_identity c JOIN feedback f
                    ON (f.workspace_id,f.id)=(c.workspace_id,c.feedback_id)
                WHERE f.workspace_id=974450 AND c.only_named
                """)).containsExactly("former-reader");
            assertThat(column(owner, """
                SELECT m.reason FROM review_item m JOIN review_item_copied_identity c
                USING (workspace_id,review_id,practice_id,item_id)
                WHERE c.workspace_id=974450 AND c.subject='author' AND m.item_id=974452
                """)).containsExactly("EARLIER_RESULT");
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
            assertThat(column(owner, "SELECT slug FROM catalog_entry WHERE slug='explain-repository'"))
                    .isEmpty();
        }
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

    @Test
    void shouldKeepResultsInTheirStandingsAndStartAQueuedItemReview() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", "-remove-repository-review.xml");
        var history = """
            SELECT jsonb_build_array(r.id,r.practice_version_id,v.meaning_key,r.outcome,r.recorded_at,r.ended_at)::text
            FROM result r JOIN practice_version v ON (v.workspace_id,v.id)=(r.workspace_id,r.practice_version_id)
            JOIN review w ON (w.workspace_id,w.id)=(r.workspace_id,r.review_id)
            WHERE r.workspace_id=992101 AND w.kind='ITEM' AND w.item_kind='scm.pull_request'
            ORDER BY r.id
            """;
        var before = column(database, history);
        assertThat(before).isNotEmpty();
        execute(database, """
            INSERT INTO review(id,workspace_id,item_id,item_kind,item_version,kind,origin,ordered_at,version_kind,audience,status)
            SELECT '00000000-0000-4000-8000-000000974471',workspace_id,item_id,item_kind,item_version,'ITEM','REQUEST',
                   now(),'ITEM_REVISION','PERSONAL','QUEUED'
            FROM result WHERE workspace_id=992101 AND id='00000000-0000-0000-0000-000000992521';
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
            SELECT '00000000-0000-4000-8000-000000974471',workspace_id,practice_id,practice_version_id,'QUEUED','ITEM'
            FROM result WHERE workspace_id=992101 AND id='00000000-0000-0000-0000-000000992521';
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version,state)
            SELECT v.id,v.workspace_id,p.practice_id,v.item_id,v.item_kind,v.item_version,'LISTED'
            FROM review v JOIN review_practice p ON (p.workspace_id,p.review_id)=(v.workspace_id,v.id)
            WHERE v.id='00000000-0000-4000-8000-000000974471';
            """);
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        assertThat(column(database, history)).isEqualTo(before);
        assertThat(column(database, """
            SELECT i.review_id FROM review_item i JOIN review_practice p USING(workspace_id,review_id,practice_id)
            JOIN practice_version v ON (v.workspace_id,v.id)=(p.workspace_id,p.practice_version_id)
            WHERE i.workspace_id=992101 AND i.review_id='00000000-0000-4000-8000-000000974471'
              AND p.status='QUEUED' AND i.state='LISTED' AND v.review_digest=practice_review_digest(v.definition)
            """)).containsExactly("00000000-0000-4000-8000-000000974471");
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        var config = new Configuration().addAnnotatedClass(Review.class);
        config.getProperties().put("hibernate.connection.datasource", source);
        config.getProperties().put("hibernate.type.json_format_mapper", new Jackson3JsonFormatMapper(new JsonMapper()));
        try (var factory = config.buildSessionFactory();
                var session = factory.openSession()) {
            var transaction = session.beginTransaction();
            var review = Objects.requireNonNull(
                    session.find(Review.class, UUID.fromString("00000000-0000-4000-8000-000000974471")));
            assertThat(review.start(Instant.now())).isTrue();
            transaction.commit();
        }
        assertThat(column(database, "SELECT status FROM review WHERE id='00000000-0000-4000-8000-000000974471'"))
                .containsExactly("RUNNING");
    }

    private static String seed(String part) throws Exception {
        try (var input = Objects.requireNonNull(RepositoryReviewRemovalMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/remove-repository-review." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
