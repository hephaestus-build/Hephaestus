package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class RepositoryReviewRemovalMigrationTest {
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
        assertThatThrownBy(() -> execute(owner, """
            INSERT INTO review (id,workspace_id,item_id,item_kind,kind,item_version,origin,ordered_at,version_kind,audience)
            VALUES (gen_random_uuid(),974450,974451,'scm.repository','SCAN','v1','REQUEST',now(),'ITEM_REVISION','OPERATIONAL')
            """)).hasStackTraceContaining("ck_review_kind");
        assertThatThrownBy(() -> execute(owner, "UPDATE review_batch SET from_at=NULL WHERE workspace_id=974450"))
                .hasStackTraceContaining("null value in column \"from_at\"");
    }

    private static String seed(String part) throws Exception {
        try (var input = Objects.requireNonNull(RepositoryReviewRemovalMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/remove-repository-review." + part + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
