package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Rows of the last release become results, quotes, problems and sightings. Review 11 found two problems. Review 12 of the
 * next revision found the first one again in other words and no longer saw the second. Feedback cites the later row.
 */
@Tag("database")
class ResultRowsMigrationTest {
    private static final String CHANGELOG = "-feat-runtime.xml";

    private TestDatabase database;

    @BeforeEach
    void setUp() throws Exception {
        database = PostgreSQLTestContainer.createDatabase(
                "result_rows_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seed(database, "result-parent.sql");
        execute(database, """
                BEGIN;
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,version_kind,
                    audience,report)
                VALUES('00000000-0000-0000-0000-000000978012',978001,978006,'scm.pull_request','ITEM','native-v2','REQUEST',
                    'QUEUED',now(),'ITEM_REVISION','PERSONAL',NULL),
                  ('00000000-0000-0000-0000-000000978013',978001,978006,'scm.pull_request','TRIAL','native-v2','TRIAL',
                    'QUEUED',now(),'ITEM_REVISION','OPERATIONAL',
                    '{"candidates":[{"practiceId":978004,"itemVersion":"native-v2","developerId":978003,"outcome":"MET"}]}');
                INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level)
                SELECT id,workspace_id,978004,978005,'READY','ITEM' FROM review
                WHERE id IN ('00000000-0000-0000-0000-000000978012','00000000-0000-0000-0000-000000978013');
                INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_kind,item_version)
                SELECT id,workspace_id,978004,item_id,item_kind,item_version FROM review
                WHERE id='00000000-0000-0000-0000-000000978012';
                INSERT INTO result(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_kind,item_version,
                    person_account_id,outcome,summary,explanation,evidence,recorded_at,ended_at,end_reason)
                VALUES('00000000-0000-0000-0000-000000978021',978001,'00000000-0000-0000-0000-000000978011',978004,978005,
                    978006,'scm.pull_request','native-v1',978003,'NOT_MET','Two problems','Why',
                    '{"citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"description.md","quote":"Retry",
                        "startLine":3,"endLine":4,"commit":"native-v1"}]}',
                    now()-interval '1 hour',now(),'REPLACED'),
                  ('00000000-0000-0000-0000-000000978022',978001,'00000000-0000-0000-0000-000000978012',978004,978005,
                    978006,'scm.pull_request','native-v2',978003,'NOT_MET','One problem','Why',NULL,now(),NULL,NULL);
                INSERT INTO problem(id,workspace_id,result_id,position,severity,summary,explanation,citations,basis,next_step,
                    identity)
                VALUES('00000000-0000-0000-0000-000000978031',978001,'00000000-0000-0000-0000-000000978021',0,'MAJOR',
                    'No limit','It goes on','[{"sourceKind":"scm.pull-request.diff","sourcePath":"diff.patch",
                        "path":"src/Main.java","side":"NEW","quote":"retry()","startLine":7,"endLine":7}]','{}','Add a limit','first'),
                  ('00000000-0000-0000-0000-000000978032',978001,'00000000-0000-0000-0000-000000978021',1,'MINOR',
                    'No name','Unclear','[{"sourceKind":"scm.pull-request.core","sourcePath":"description.md","quote":"x"}]','{}',
                    NULL,'second'),
                  ('00000000-0000-0000-0000-000000978033',978001,'00000000-0000-0000-0000-000000978022',0,'CRITICAL',
                    'Still no limit','It goes on','[{"sourceKind":"scm.pull-request.diff","sourcePath":"diff.patch",
                        "quote":"retry(now)"}]','{}',NULL,'third');
                INSERT INTO problem_lineage(id,workspace_id,result_id,prior_result_id,problem_id,prior_problem_id,comparison,
                    recorded_at)
                VALUES(gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978022','00000000-0000-0000-0000-000000978021',
                    '00000000-0000-0000-0000-000000978033','00000000-0000-0000-0000-000000978031','UPDATED',now()),
                  (gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978022','00000000-0000-0000-0000-000000978021',
                    NULL,'00000000-0000-0000-0000-000000978032','ABSENT',now());
                INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,
                    created_at,delivered_at)
                VALUES('00000000-0000-0000-0000-000000978041',978001,'00000000-0000-0000-0000-000000978012',978006,
                    'scm.pull_request',978003,'ON_WORK','DELIVERED','Add a limit.',now(),now());
                INSERT INTO text_source(id,workspace_id,feedback_id,result_id,problem_id,person_account_id,ordinal)
                VALUES('00000000-0000-0000-0000-000000978043',978001,'00000000-0000-0000-0000-000000978041',
                    '00000000-0000-0000-0000-000000978022','00000000-0000-0000-0000-000000978033',978003,0);
                COMMIT;
                """);
    }

    @Test
    void shouldKeepOneProblemWithASightingOfEachResult() throws Exception {
        upgrade();

        assertThat(column(database, """
                SELECT right(p.id::text,2) || '|' || p.key || '|' || p.about_account_id || '|' || p.about_role
                FROM problem p WHERE p.workspace_id=978001 ORDER BY p.id
                """))
                .as("the key is the newest identity")
                .containsExactly("31|third|978003|AUTHOR", "32|second|978003|AUTHOR");
        assertThat(column(database, """
                SELECT right(result_id::text,2) || '|' || right(problem_id::text,2) || '|' || seen || '|'
                    || COALESCE(severity || '|' || statement || '|' || COALESCE(next_step,'none'), 'no words')
                FROM sighting WHERE workspace_id=978001 ORDER BY result_id,problem_id
                """))
                .containsExactly(
                        "21|31|true|MAJOR|No limit|Add a limit",
                        "21|32|true|MINOR|No name|none",
                        "22|31|true|CRITICAL|Still no limit|none",
                        "22|32|false|no words");
        assertThat(column(database, """
                SELECT right(result_id::text,2) || '|' || right(problem_id::text,2) FROM text_source WHERE workspace_id=978001
                """))
                .as("feedback cites the one row of its problem")
                .containsExactly("22|31");
    }

    @Test
    void shouldKeepEachQuoteWithItsPlaceAndTheResultsWithTheirSubject() throws Exception {
        upgrade();

        assertThat(column(database, """
                SELECT right(result_id::text,2) || '|' || ordinal || '|' || COALESCE(right(problem_id::text,2),'-') || '|' || use
                    || '|' || source || '|' || COALESCE(path,source_path) || '|' || COALESCE(from_pos::text,'-') || '|' || quote
                    || '|' || (item_id=978006) || '|' || (digest=encode(sha256(convert_to(quote,'UTF8')),'hex'))
                FROM evidence WHERE workspace_id=978001 ORDER BY result_id,ordinal
                """))
                .containsExactly(
                        "21|0|-|CLAIM|scm.pull-request.core|description.md|3|Retry|true|true",
                        "21|1|31|CLAIM|scm.pull-request.diff|src/Main.java|7|retry()|true|true",
                        "21|2|32|CLAIM|scm.pull-request.core|description.md|-|x|true|true",
                        "22|0|31|CLAIM|scm.pull-request.diff|diff.patch|-|retry(now)|true|true");
        assertThat(column(database, """
                SELECT right(id::text,2) || '|' || revision || '|' || about_account_id || '|' || about_role || '|'
                    || array_to_string(source_kinds,',') || '|' || num_nonnulls(target_id,workflow_key,workflow_version_id)
                FROM result WHERE workspace_id=978001 ORDER BY id
                """))
                .containsExactly(
                        "21|native-v1|978003|AUTHOR|scm.pull-request.core,scm.pull-request.diff|0",
                        "22|native-v2|978003|AUTHOR|scm.pull-request.diff|0");
        assertThat(column(database, """
                SELECT jsonb_path_query_first(report,'$.candidates[0]')::text FROM review
                WHERE id='00000000-0000-0000-0000-000000978013'
                """))
                .containsExactly("{\"about\": {\"role\": \"AUTHOR\", \"accountId\": 978003}, \"outcome\": \"MET\","
                        + " \"revision\": \"native-v2\", \"practiceId\": 978004}");
    }

    @Test
    void shouldStopWhileAThreadStillWaitsForAProblemOfTheLastRelease() throws Exception {
        execute(database, """
                INSERT INTO event_publication(id,listener_id,event_type,serialized_event,publication_date)
                VALUES('00000000-0000-0000-0000-000000978071',
                    'x.FeedbackThreadResolver.recorded(x.ProblemLineageRecorded)','x','{}',now())
                """);
        assertThatThrownBy(this::upgrade).rootCause().hasMessageContaining("Feedback threads still wait for an answer");
        assertThat(column(database, "SELECT count(*)::text FROM problem_lineage WHERE workspace_id=978001"))
                .as("nothing changed")
                .containsExactly("2");

        execute(
                database,
                "UPDATE event_publication SET completion_date=now() WHERE id='00000000-0000-0000-0000-000000978071'");
        upgrade();
        assertThat(column(database, "SELECT count(*)::text FROM sighting WHERE workspace_id=978001"))
                .containsExactly("4");
    }

    private void upgrade() throws Exception {
        try (var connection = PracticeMigrationFixture.dataSource(database).getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }
}
