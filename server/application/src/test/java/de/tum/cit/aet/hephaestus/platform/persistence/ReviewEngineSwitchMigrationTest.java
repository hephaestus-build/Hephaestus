package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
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

@Tag("database")
class ReviewEngineSwitchMigrationTest {
    private static final String CHANGELOG = "-feat-review-call-journal.xml";
    private static final String CONTEXT = "prod";
    private static final String JOB = "'00000000-0000-0000-0000-000000978020'";
    private static final String KEPT_JOB = "'00000000-0000-0000-0000-000000978021'";
    private static final String OLD_CALL = "'00000000-0000-0000-0000-000000978030'";
    private static final String COPY = "'00000000-0000-0000-0000-000000978040'";
    private static final String KEPT_COPY = "'00000000-0000-0000-0000-000000978041'";
    private static final String EXPIRED_COPY = "'00000000-0000-0000-0000-000000978042'";
    private static final String PARENT = "'00000000-0000-0000-0000-000000978035'";
    private static final String READER = "'00000000-0000-0000-0000-000000978050'";
    private static final String ADMITTED = "'00000000-0000-0000-0000-000000978012'";
    private static final String WORDS = """
            {"label":"person-marker","asked":{"prompt":"person-marker","parts":[{"title":"person-marker"}]},
             "did":[{"on":"person-marker"}],"answer":"person-marker","places":[{"quote":"person-marker"}],
             "refused":[{"answer":"person-marker","reasons":["person-marker"]}],
             "failure":{"message":"person-marker"},"log":[{"text":"person-marker"}],
             "read":{"s":{"gaps":["person-marker"]}}}
            """;
    private static final String REVIEW_ROWS = """
            SELECT to_jsonb(r)::text FROM review r WHERE r.workspace_id=978001 ORDER BY r.item_id,r.id
            """;
    private static final String JOB_ROWS = """
            SELECT to_jsonb(j)::text FROM review_job j WHERE j.workspace_id=978001 ORDER BY j.id
            """;
    private static final String USAGE_ROWS = """
            SELECT to_jsonb(e)::text FROM llm_usage_event e WHERE e.workspace_id=978001 ORDER BY e.id
            """;
    private static final String PERSONAL_ROWS = """
            SELECT call_key FROM review_step s WHERE workspace_id=978001
              AND to_jsonb(s)::text LIKE '%person-marker%' ORDER BY call_key
            """;

    @Test
    void shouldReplaceOnlyTheJournalAndKeepItsPrivacyRules() throws Exception {
        var name = "review_switch_" + UUID.randomUUID().toString().replace("-", "");
        var db = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(db);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        seedOldEngine(owner);
        var reviews = PracticeMigrationFixture.column(owner, REVIEW_ROWS);
        var jobs = PracticeMigrationFixture.column(owner, JOB_ROWS);
        var usage = PracticeMigrationFixture.column(owner, USAGE_ROWS);
        assertThat(reviews).hasSize(7);
        assertThat(jobs).hasSize(2);
        assertThat(usage).singleElement().asString().contains("\"call_state\": \"OPEN\"");

        String path;
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            path = liquibase.listUnrunChangeSets(new Contexts(CONTEXT), new LabelExpression()).stream()
                    .map(change -> change.getFilePath())
                    .filter(file -> file.endsWith(CHANGELOG))
                    .findFirst()
                    .orElseThrow();
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(owner, REVIEW_ROWS)).isEqualTo(reviews);
        assertThat(PracticeMigrationFixture.column(owner, JOB_ROWS)).isEqualTo(jobs);
        assertThat(PracticeMigrationFixture.column(owner, USAGE_ROWS)).isEqualTo(usage);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT id::text FROM review_step WHERE id=" + OLD_CALL))
                .isEmpty();
        assertThat(PracticeMigrationFixture.column(owner, "SELECT body FROM feedback WHERE review_id=" + ADMITTED))
                .containsExactly("An earlier text.");
        assertThat(PracticeMigrationFixture.column(owner, "SELECT state FROM review_feedback WHERE id=" + READER))
                .containsExactly("OPEN");
        seedJournal(owner);
        assertWorkspaceIsolation(db);
        assertPrivateCallCannotHaveAParent(db);

        var history = PracticeMigrationFixture.column(
                owner, "SELECT to_jsonb(d)::text FROM databasechangelog d ORDER BY orderexecuted");
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        path,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            assertThat(liquibase.listUnrunChangeSets(new Contexts(CONTEXT), new LabelExpression()))
                    .isEmpty();
            liquibase.update(new Contexts(CONTEXT), new LabelExpression());
        }
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT to_jsonb(d)::text FROM databasechangelog d ORDER BY orderexecuted"))
                .isEqualTo(history);
        assertThat(PracticeMigrationFixture.column(owner, PERSONAL_ROWS)).hasSize(6);
        PracticeMigrationFixture.execute(owner, "DELETE FROM review_feedback WHERE id=" + READER);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT reader_id::text FROM review_step WHERE call_key=repeat('f',64)"))
                .containsExactly(READER.replace("'", ""));
        // Only Reviews will delete this call when the feedback reader is removed.
        PracticeMigrationFixture.execute(owner, "DELETE FROM review_step WHERE reader_id=" + READER);

        PracticeMigrationFixture.execute(owner, "SELECT expire_review_steps(now()-interval '24 hours', 10)");
        assertThat(PracticeMigrationFixture.column(owner, PERSONAL_ROWS))
                .containsExactly("a".repeat(64), "b".repeat(64));
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE review_step SET status='STOPPED', reason='TIME', ended_at=now() WHERE call_key=repeat('e',64)");

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            assertThat(statement.executeUpdate("DELETE FROM review_step WHERE id=" + PARENT))
                    .isOne();
            try (var rows = statement.executeQuery(
                    "SELECT call_key FROM review_step WHERE job_id=" + JOB + " ORDER BY call_key")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("e".repeat(64));
                assertThat(rows.next()).isFalse();
            }
            connection.rollback();
        }

        seedJournalContent(owner);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT status FROM review_step WHERE id=" + PARENT + " AND started_at IS NULL"))
                .containsExactly("RUNNING");
        PracticeMigrationFixture.execute(owner, "SELECT erase_review_steps(978001, ARRAY[" + JOB + "]::uuid[])");
        assertThat(PracticeMigrationFixture.column(owner, PERSONAL_ROWS))
                .containsExactly("c".repeat(64), "d".repeat(64));
        PracticeMigrationFixture.execute(
                owner, "SELECT clear_review_steps(978001, ARRAY[" + KEPT_JOB + "]::uuid[], " + KEPT_COPY + "::uuid)");
        assertThat(PracticeMigrationFixture.column(owner, PERSONAL_ROWS)).containsExactly("d".repeat(64));

        PracticeMigrationFixture.execute(owner, "DELETE FROM practice WHERE id=978007 AND workspace_id=978001");
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT call_key FROM review_step WHERE practice_id IS NULL ORDER BY call_key"))
                .containsExactly("c".repeat(64), "d".repeat(64));
        PracticeMigrationFixture.execute(owner, """
                BEGIN;
                UPDATE agent_run SET state='LEASED', lease_epoch=1, leased_until=now()+interval '1 hour', started_at=now()
                    WHERE id=(SELECT run_id FROM review_job WHERE id=%s);
                UPDATE review_job SET status='RUNNING', started_at=now(), attempt=1 WHERE id=%s;
                UPDATE review_step SET job_attempt=1,lease_epoch=1 WHERE job_id=%s AND call_key=repeat('c',64);
                UPDATE review_job SET status='TIMED_OUT', completed_at=now() WHERE id=%s;
                UPDATE agent_run SET state='ENDED',leased_until=NULL,stop_reason='DEADLINE',ended_at=now(),attempt=1
                    WHERE id=(SELECT run_id FROM review_job WHERE id=%s);
                COMMIT;
                """.formatted(KEPT_JOB, KEPT_JOB, KEPT_JOB, KEPT_JOB, KEPT_JOB));
        assertCanCloseWithoutWorkspaceBinding(db);
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT reason FROM review_step WHERE job_id=" + KEPT_JOB + " ORDER BY call_key"))
                .containsExactly("TIME", "INTERRUPTED");
        PracticeMigrationFixture.execute(owner, "DELETE FROM review_job WHERE id=" + KEPT_JOB);
        assertThat(PracticeMigrationFixture.column(owner, "SELECT id::text FROM review_step WHERE job_id=" + KEPT_JOB))
                .isEmpty();
    }

    private static void assertCanCloseWithoutWorkspaceBinding(TestDatabase db) throws Exception {
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SET LOCAL ROLE hephaestus_app");
            statement.execute("SET LOCAL hephaestus.owner_workspace = '978002'");
            String close =
                    "SELECT kind, reason, calls FROM close_review_steps(978001," + KEPT_JOB + ") ORDER BY kind, reason";
            try (var rows = statement.executeQuery(close)) {
                assertThat(rows.next()).isFalse();
            }
            connection.rollback();

            statement.execute("SET LOCAL ROLE hephaestus_app");
            try (var rows = statement.executeQuery(close)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString("kind")).isEqualTo("WORKFLOW");
                assertThat(rows.getString("reason")).isEqualTo("INTERRUPTED");
                assertThat(rows.getLong("calls")).isOne();
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString("kind")).isEqualTo("WORKFLOW");
                assertThat(rows.getString("reason")).isEqualTo("TIME");
                assertThat(rows.getLong("calls")).isOne();
                assertThat(rows.next()).isFalse();
            }
            try (var rows = statement.executeQuery(close)) {
                assertThat(rows.next()).isFalse();
            }
            connection.commit();
        }
    }

    private static void seedJournalContent(TestDatabase db) {
        PracticeMigrationFixture.execute(
                db,
                "UPDATE review_step SET content='" + WORDS + "'::jsonb, content_bytes=octet_length('" + WORDS + "')");
    }

    private static void seedOldEngine(TestDatabase db) throws Exception {
        try (var file = Objects.requireNonNull(
                ReviewEngineSwitchMigrationTest.class.getResourceAsStream("/db/practice-native/result-parent.sql"))) {
            PracticeMigrationFixture.execute(db, new String(file.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(db, """
                BEGIN;
                UPDATE review SET status='RUNNING', engine_build=repeat('a',64)
                    WHERE id='00000000-0000-0000-0000-000000978011';
                INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,stop_reason,
                                   ordered_at,completed_at,version_kind,audience,sealed_at,engine_build)
                SELECT ('00000000-0000-0000-0000-00000097801' || n)::uuid,978001,978006,'scm.pull_request','ITEM',
                    'switch-' || n,'REQUEST',status,reason,now(),CASE WHEN n BETWEEN 3 AND 6 THEN now() END,'ITEM_REVISION',
                    'PERSONAL',CASE WHEN n=2 THEN now() END,CASE WHEN n=2 THEN repeat('a',64) END
                FROM (VALUES (2,'RUNNING',NULL),(3,'COMPLETE',NULL),(4,'PARTIAL','EXECUTION_INCOMPLETE'),
                             (5,'FAILED','EXECUTION_FAILED'),(6,'CANCELLED','CANCELLED'),(7,'QUEUED',NULL)) AS r(n,status,reason);

                INSERT INTO agent_run(id,workspace_id,kind,holder,band,concurrency_key,state,lease_epoch,leased_until,started_at)
                VALUES ('00000000-0000-0000-0000-000000978025',978001,'REVIEW','SANDBOX','BATCH','switch-1',
                        'LEASED',1,now()+interval '1 hour',now()),
                       ('00000000-0000-0000-0000-000000978026',978001,'REVIEW_COMPOSE','SANDBOX','BATCH','switch-2',
                        'QUEUED',0,NULL,NULL);

                INSERT INTO review_job(id,review_id,workspace_id,submitted_at,trace_id,input,config_snapshot,run_id,
                                       status,started_at,admission_attempt,admission_digest)
                VALUES ('00000000-0000-0000-0000-000000978020','00000000-0000-0000-0000-000000978011',978001,
                       now(),repeat('f',32),'{}','{}','00000000-0000-0000-0000-000000978025','RUNNING',now(),NULL,NULL),
                       ('00000000-0000-0000-0000-000000978021','00000000-0000-0000-0000-000000978012',978001,
                       now(),repeat('e',32),'{}','{}','00000000-0000-0000-0000-000000978026','QUEUED',NULL,0,repeat('b',64));

                INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)
                VALUES (%s,978001,%s,'READY','{"attempt":0,"dependencies":"COMPLETE","identities":[]}'),
                       (%s,978001,%s,'READY',jsonb_build_object('attempt',0,'dependencies','COMPLETE',
                           'identities','[]'::jsonb,'copy',jsonb_build_object('expiresAt',now()-interval '1 day'))),
                       (%s,978001,%s,'READY',jsonb_build_object('attempt',1,'dependencies','COMPLETE',
                           'identities','[]'::jsonb,'copy',jsonb_build_object('expiresAt',now()-interval '1 day')));
                UPDATE person_evidence_copy SET payload=payload||jsonb_build_object(
                    'copy',jsonb_build_object('expiresAt',now()+interval '1 day')) WHERE id=%s;

                INSERT INTO review_step(id,workspace_id,job_id,path,kind,evidence_copy_id,job_attempt,run_id,lease_epoch,
                      workflow_digest,input_digest,lost_calls,status,started_at,content,content_bytes)
                SELECT %s,workspace_id,id,'read','AGENT',%s,0,run_id,1,
                      repeat('a',64),repeat('b',64),0,'RUNNING',now(),'{"key":"old words"}',22
                FROM review_job WHERE id=%s;

                INSERT INTO llm_usage_event(id,workspace_id,job_type,source_type,source_id,review_id,review_step_id,
                                            model_kind,started_at,occurred_at,run_id,lease_epoch,call_state,cost_bound_usd)
                SELECT gen_random_uuid(),j.workspace_id,'REVIEW','REVIEW_JOB',j.id,j.review_id,s.id,
                       'CHAT',now(),now(),j.run_id,1,'OPEN',0.001
                FROM review_step s JOIN review_job j ON j.id=s.job_id WHERE s.id=%s;

                INSERT INTO review_feedback(id,workspace_id,review_id,audience,account_id,state)
                VALUES (%s,978001,%s,'PERSON',978003,'OPEN');
                INSERT INTO feedback(id,workspace_id,review_id,person_account_id,destination,state,body)
                VALUES (gen_random_uuid(),978001,%s,978003,'PRACTICE_PAGE','READY','An earlier text.');
                COMMIT;
                """.formatted(
                        COPY,
                        JOB,
                        KEPT_COPY,
                        KEPT_JOB,
                        EXPIRED_COPY,
                        JOB,
                        COPY,
                        OLD_CALL,
                        COPY,
                        JOB,
                        OLD_CALL,
                        READER,
                        ADMITTED,
                        ADMITTED));
    }

    private static void seedJournal(TestDatabase db) {
        PracticeMigrationFixture.execute(db, """
                BEGIN;
                INSERT INTO practice(id,workspace_id,slug,kind,current_version_id,feedback_mode)
                VALUES (978007,978001,'removed-practice','scm.pull_request',978008,'AUTOMATIC');
                INSERT INTO practice_version(id,workspace_id,practice_id,number,definition)
                SELECT 978008,978001,978007,1,definition FROM practice_version WHERE id=978005;
                COMMIT;
                INSERT INTO review_step (id,workspace_id,job_id,call_key,input_digest,kind,practice_id,evidence_copy_id,
                    job_attempt,run_id,lease_epoch,status,asked_at,content,content_bytes,phase,branch,model,effort)
                SELECT CASE WHEN k='a' THEN '00000000-0000-0000-0000-000000978035'::uuid ELSE gen_random_uuid() END,
                    j.workspace_id,j.id,repeat(k,64),repeat('b',64),kind,978007,copy,0,j.run_id,1,'RUNNING',
                    now()-interval '48 hours',words,octet_length(words::text),'Judge','2.3/1.1',model,effort
                FROM (VALUES ('a',%s::uuid,%s::uuid,'WORKFLOW',NULL,NULL),
                             ('b',%s::uuid,%s::uuid,'AGENT','STRONG','MEDIUM'),
                             ('c',%s::uuid,gen_random_uuid(),'WORKFLOW',NULL,NULL),
                             ('d',%s::uuid,%s::uuid,'WORKFLOW',NULL,NULL),
                             ('e',%s::uuid,%s::uuid,'WORKFLOW',NULL,NULL)) AS v(k,job,copy,kind,model,effort)
                JOIN review_job j ON j.id=v.job
                CROSS JOIN LATERAL (SELECT '%s'::jsonb words) c;
                UPDATE review_step SET parent_id='00000000-0000-0000-0000-000000978035'
                    WHERE workspace_id=978001 AND call_key=repeat('b',64);
                INSERT INTO review_step (id,workspace_id,job_id,call_key,input_digest,kind,model,reader_id,evidence_copy_id,
                    job_attempt,run_id,lease_epoch,status,asked_at,content,content_bytes)
                SELECT gen_random_uuid(),j.workspace_id,j.id,repeat('f',64),repeat('b',64),'AGENT','STRONG',%s,%s,
                    0,j.run_id,1,'RUNNING',now(),'%s'::jsonb,octet_length('%s')
                FROM review_job j WHERE j.id=%s;
                """.formatted(
                        JOB,
                        COPY,
                        JOB,
                        COPY,
                        KEPT_JOB,
                        KEPT_JOB,
                        KEPT_COPY,
                        JOB,
                        EXPIRED_COPY,
                        WORDS,
                        READER,
                        KEPT_COPY,
                        WORDS,
                        WORDS,
                        KEPT_JOB));
    }

    private static void assertPrivateCallCannotHaveAParent(TestDatabase db) throws Exception {
        try (var connection = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("SET LOCAL ROLE hephaestus_app");
            statement.execute("SET LOCAL hephaestus.owner_workspace = '978001'");
            assertThatThrownBy(() -> statement.executeUpdate("""
                    UPDATE review_step SET parent_id=(
                        SELECT id FROM review_step WHERE workspace_id=978001 AND call_key=repeat('d',64)
                    ) WHERE workspace_id=978001 AND call_key=repeat('f',64)
                    """))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            error -> assertThat(error.getSQLState()).isEqualTo("23514"));
            connection.rollback();
        }
    }

    private static void assertWorkspaceIsolation(TestDatabase db) throws Exception {
        try (var reader = DriverManager.getConnection(db.jdbcUrl(), db.username(), db.password());
                var statement = reader.createStatement()) {
            reader.setAutoCommit(false);
            statement.execute("SET LOCAL ROLE hephaestus_app");
            statement.execute("SET LOCAL hephaestus.owner_workspace = '978002'");
            assertThat(statement.executeUpdate("UPDATE review_step SET content=NULL WHERE job_id=" + JOB))
                    .isZero();
            try (var rows = statement.executeQuery("SELECT id FROM review_step WHERE job_id=" + JOB)) {
                assertThat(rows.next()).isFalse();
            }
            statement.execute("SET LOCAL hephaestus.owner_workspace = '978001'");
            try (var rows = statement.executeQuery("SELECT id FROM review_step WHERE job_id=" + JOB)) {
                assertThat(rows.next()).isTrue();
            }
            assertThatThrownBy(() -> statement.executeUpdate("""
                    UPDATE review_step SET parent_id=%s
                    WHERE job_id=%s AND call_key=repeat('e',64)
                    """.formatted(PARENT, JOB)))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            error -> assertThat(error.getSQLState()).isEqualTo("23503"));
            reader.rollback();
        }
    }
}
