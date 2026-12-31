package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class ReviewPeopleMigrationTest {
    private static final String CHANGELOG = "-feat-review-call-journal.xml";

    /** The upgrade floor predates workflow packages. Only the schema just before this change has the old manifest. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldConvertTheSeededReviewsAndPracticeFromEachRelease(String release) throws Exception {
        var name = "review_people_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = new Liquibase(
                                "db/master.xml",
                                new ClassLoaderResourceAccessor(),
                                DatabaseFactory.getInstance()
                                        .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.withTheToolOfItems(database, seed("seed")));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(database, seed("expect"));
    }

    @Test
    void shouldOnlyNamePeopleInTheRequestersOwnTrialsWhenNoWorkspaceIsBound() {
        var name = "review_access_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "prod");
        NativePracticeFixture.seed(database, "result-parent.sql");
        PracticeMigrationFixture.execute(database, """
                INSERT INTO account(id,display_name,status) VALUES(978007,'Requester','ACTIVE');
                UPDATE review SET requested_by_id=978007 WHERE workspace_id=978001;
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,requested_by_id,
                                   ordered_at,version_kind,audience)
                SELECT ('00000000-0000-0000-0000-0000009780' || n)::uuid,978001,978006,'scm.pull_request',
                       'TRIAL','native-v1','TRIAL',requester,now(),'ITEM_REVISION','OPERATIONAL'
                FROM (VALUES (12,978003),(13,978007)) trials(n,requester)
                """);
        var app = PostgreSQLTestContainer.asApplication(database);
        var insert = """
                BEGIN;
                SET LOCAL hephaestus.owner_account = '978007';
                INSERT INTO review_person(workspace_id,review_id,account_id,role)
                VALUES(978001,'00000000-0000-0000-0000-0000009780%d',978003,'AUTHOR');
                COMMIT;
                """;
        for (int refused : List.of(11, 12)) {
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(app, insert.formatted(refused)))
                    .as("own item review or another account's trial: %s", refused)
                    .rootCause()
                    .hasMessageContaining("row-level security policy for table \"review_person\"");
        }
        PracticeMigrationFixture.execute(app, insert.formatted(13));
        assertThat(PracticeMigrationFixture.column(database, """
                SELECT right(review_id::text,2) FROM review_person WHERE workspace_id=978001 AND account_id=978003
                """)).containsExactly("13");
    }

    private static String seed(String suffix) throws Exception {
        try (var input = Objects.requireNonNull(ReviewPeopleMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/review-engine." + suffix + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void shouldEndAnOpenReviewWithoutDiscardingItsSavedResultOrInventingWorkflowFacts() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        NativePracticeFixture.seed(database, "result-parent.sql");
        PracticeMigrationFixture.execute(
                database,
                NativePracticeFixture.insertResult("MET", "'{}'")
                        .replace("summary,facts", "summary,coverage")
                        .replace("revision,about_account_id,about_role", "item_version,person_account_id")
                        .replace("978003,'AUTHOR'", "978003"));
        PracticeMigrationFixture.execute(database, """
            INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,completed_at,version_kind,audience)
            SELECT x.id::uuid,v.workspace_id,v.item_id,v.item_kind,v.kind,v.item_version,v.origin,
                x.status,now(),CASE WHEN x.status='COMPLETE' THEN now() END,v.version_kind,v.audience
            FROM review v CROSS JOIN (VALUES
                ('00000000-0000-0000-0000-000000978012','COMPLETE'),
                ('00000000-0000-0000-0000-000000978013','QUEUED'),
                ('00000000-0000-0000-0000-000000978015','RUNNING'),
                ('00000000-0000-0000-0000-000000978014','COMPLETE')) x(id,status)
            WHERE v.workspace_id=978001;
            INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
            SELECT 978015,workspace_id,practice_id,2,jsonb_set(definition,'{about}','"UNKNOWN"')
            FROM practice_version WHERE id=978005;
            INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,reason,level)
            SELECT id,workspace_id,978004,CASE WHEN id::text LIKE '%14' THEN 978015 ELSE 978005 END,
                CASE WHEN id::text LIKE '%14' THEN 'WITHHELD' WHEN status='COMPLETE' THEN 'DONE' ELSE status END,
                CASE WHEN id::text LIKE '%14' THEN 'VERSION_UNAVAILABLE' END,'ITEM'
            FROM review WHERE workspace_id=978001 AND id::text NOT LIKE '%11';
            INSERT INTO account(id,display_name,status) VALUES(978009,'Gone','DELETED');
            INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version,state,result_id,detail)
            SELECT id,workspace_id,978004,item_id,item_kind,item_version,
                CASE WHEN id::text LIKE '%12' THEN 'REUSED' ELSE 'STAGED' END,
                CASE WHEN id::text LIKE '%12' THEN '00000000-0000-0000-0000-000000978021'::uuid END,
                jsonb_build_object('developerId',CASE WHEN id::text LIKE '%15' THEN 978009 ELSE 978003 END)
            FROM review WHERE workspace_id=978001 AND id::text NOT LIKE '%11';
            UPDATE review_item SET state='JUDGED',result_id='00000000-0000-0000-0000-000000978021',
                detail='{"developerId":978003}' WHERE workspace_id=978001 AND state='LISTED';
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,started_at,leased_until,lease_epoch,
                reap_failures,reap_failed_at,reap_retry_at)
            VALUES('00000000-0000-0000-0000-000000978031',978001,'REVIEW','BACKGROUND','review:978013','LEASED',1,
                now(),now()+interval '1 hour',1,1,now(),now()+interval '1 minute');
            INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,attempt,ended_at,stop_reason,lease_epoch)
            VALUES('00000000-0000-0000-0000-000000978035',978001,'REVIEW','BACKGROUND','review:978013','ENDED',1,
                now(),'DEADLINE',1);
            INSERT INTO review_job(id,review_id,workspace_id,run_id,status,submitted_at,trace_id,input,config_snapshot)
            VALUES('00000000-0000-0000-0000-000000978032','00000000-0000-0000-0000-000000978013',978001,
                '00000000-0000-0000-0000-000000978031','RUNNING',now(),'upgrade','{}','{}');
            INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,run_id,lease_epoch,model_kind,
                call_state,occurred_at,started_at)
            VALUES('00000000-0000-0000-0000-000000978033',978001,'REVIEW','REVIEW_JOB',
                '00000000-0000-0000-0000-000000978032','00000000-0000-0000-0000-000000978031',1,'CHAT','OPEN',now(),now()),
                ('00000000-0000-0000-0000-000000978034',978001,'REVIEW','REVIEW_JOB',
                '00000000-0000-0000-0000-000000978032','00000000-0000-0000-0000-000000978035',1,'CHAT','OPEN',now(),now());
            """);
        PracticeMigrationFixture.execute(database, PracticeMigrationFixture.statement(CHANGELOG, 4));
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT r.state || '|' || j.status || '|' || e.call_state || '|' || e.pricing_state || '|' || e.unreported_calls
            FROM agent_run r JOIN review_job j ON j.run_id=r.id JOIN llm_usage_event e ON e.run_id=r.id
            WHERE r.workspace_id=978001
            """))
                .containsExactly("ENDED|CANCELLED|SETTLED|UNPRICED|1");
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT call_state FROM llm_usage_event WHERE workspace_id=978001"))
                .as("the open calls of the last run and of an earlier one")
                .containsExactly("SETTLED", "SETTLED");
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT m.state || '|' || m.reason || '|' || p.status || '|' || p.reason
            FROM review_item m JOIN review_practice p USING(workspace_id,review_id,practice_id)
            WHERE m.workspace_id=978001 AND m.state<>'JUDGED' ORDER BY m.review_id
            """))
                .containsExactly(
                        "WITHHELD|EARLIER_RESULT|WITHHELD|EARLIER_RESULT",
                        "WITHHELD|ENGINE_CHANGED|WITHHELD|ENGINE_CHANGED",
                        "WITHHELD|VERSION_UNAVAILABLE|WITHHELD|VERSION_UNAVAILABLE",
                        "WITHHELD|ENGINE_CHANGED|WITHHELD|ENGINE_CHANGED");
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT right(review_id::text,2) || '|' || coalesce(about,'nobody') FROM review_practice
            WHERE workspace_id=978001 ORDER BY review_id
            """))
                .as("the role that each pinned definition names, and none that this release does not know")
                .containsExactly("11|AUTHOR", "12|AUTHOR", "13|AUTHOR", "14|nobody", "15|AUTHOR");
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT right(review_id::text,2) FROM review_person WHERE workspace_id=978001 ORDER BY review_id
            """))
                .as("no account that is gone")
                .containsExactly("11", "12", "13");
        assertThat(PracticeMigrationFixture.column(database, """
            SELECT v.status || '|' || v.stop_reason || '|' || r.outcome || '|' || (r.facts IS NULL)::text
                || '|' || p.role || '|' || p.account_id
            FROM review v JOIN result r ON (v.workspace_id,v.id)=(r.workspace_id,r.review_id)
            JOIN review_person p ON (p.workspace_id,p.review_id)=(r.workspace_id,r.review_id)
            WHERE v.workspace_id=978001
            """))
                .containsExactly("CANCELLED|ENGINE_CHANGED|MET|true|AUTHOR|978003");
    }
}
