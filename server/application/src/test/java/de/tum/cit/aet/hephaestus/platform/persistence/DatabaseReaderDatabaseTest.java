package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.containers.Container.ExecResult;

/**
 * The read-only login of the chart's {@code files/database-reader.sql}: it reads the allowlisted columns of the review
 * queue, and no other column, no table with row-level security and no write.
 */
@Tag("database")
class DatabaseReaderDatabaseTest {

    private static final String DATABASE = "hephaestus_reader_installed";
    private static final String READER = "hephaestus_reader";
    private static final long ITEM_ID = 917_001L;
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID PERSONAL_TURN_ID = UUID.randomUUID();
    private static final UUID CONVERSATION_TURN_ID = UUID.randomUUID();
    private static final UUID MENTOR_ATTEMPT_ID = UUID.randomUUID();

    /**
     * A finished job's output: the runner's timings beside learner text, a free-text end error, and per-turn texts and
     * keys that the timing projection must drop.
     */
    private static final String JOB_OUTPUT = """
            {"result": "LEARNER TEXT",
             "runnerDebug": {
               "end": {"event": "review.failed", "reason": "ceiling_before_start", "error": "LEARNER error text"},
               "turns": [{"practiceSlug": "small-commits", "label": "review", "phase": "practice",
                          "durationMs": 1200, "calls": 3, "stored": 1, "refused": 0,
                          "modelError": false, "runtimeError": false,
                          "modelFailures": {"TIMEOUT": 1, "note": "LEARNER note"},
                          "modelCallTiming": {"timedCalls": 3, "elapsedMs": 900},
                          "stoppedBy": "budget",
                          "inputTokens": 61000, "outputTokens": 900, "lastPromptTokens": 30500,
                          "refusalReasons": ["LEARNER refusal"], "toolErrorReasons": ["LEARNER tool error"]}]}}""";

    /** The reader's current password and last day: a test that runs the script again sets new ones. */
    private static String password = "reader-" + UUID.randomUUID();

    private static int daysOfAccess = 7;

    /** A migrated database with the roles of the chart and one item, which the reader may partly read. */
    private static final TestDatabase INSTALLED = install();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createMigratedDatabase(DATABASE);
        PostgreSQLTestContainer.applyDatabaseRoles(DATABASE);
        try (Connection connection = connect(database);
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            // The item's workspace is not part of this fixture: the replica role skips the foreign keys.
            statement.execute("SET LOCAL session_replication_role = replica");
            statement.execute("INSERT INTO public.item (id, workspace_id, kind, source_id) VALUES (" + ITEM_ID + ", "
                    + ITEM_ID + ", 'github.issue', 42)");
            statement.execute("""
                    INSERT INTO public.review_occasion (id,workspace_id,item_id,event_id,name,occurred_at,state,reason,decided_at,
                        retry_at,wake_id,wake_at,wake_attempted_at,wake_retry_at,source_unavailable)
                    VALUES ('%s',%d,%d,'%s','scm.issue.opened',now(),'WAITING','QUIET_WINDOW',now(),
                        now()+interval '1 minute',gen_random_uuid(),now(),now(),'2026-01-02T00:05:00Z',true)
                    """.formatted(JOB_ID, ITEM_ID, ITEM_ID, JOB_ID));
            statement.execute("""
                    INSERT INTO public.review_job (id, review_id, workspace_id, run_id, submitted_at, status,
                        completed_at, processing_status, trace_id, input, config_snapshot, output)
                    VALUES ('%s', gen_random_uuid(), %d, gen_random_uuid(), now(), 'COMPLETED', now(), 'DONE',
                        'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', '{}',
                        '{"timeoutSeconds": 900, "reviewSessionLimit": 6, "model": {"slug": "LEARNER"}}', '%s')
                    """.formatted(JOB_ID, ITEM_ID, JOB_OUTPUT));
            statement.execute("""
                    INSERT INTO public.composition_record (id, workspace_id, review_id, public_review_at)
                    SELECT gen_random_uuid(), workspace_id, review_id, '2026-01-01 10:00+00'
                    FROM public.review_job WHERE id = '%s'
                    """.formatted(JOB_ID));
            statement.execute("""
                    INSERT INTO public.composition_record (id, workspace_id, review_id, job_id,
                        practice_page_prepared_at, conversation_prepared_at, public_review_digest)
                    SELECT gen_random_uuid(), workspace_id, review_id, id,
                        '2026-01-01 10:01+00', '2026-01-01 10:02+00', repeat('a', 64)
                    FROM public.review_job WHERE id = '%s'
                    """.formatted(JOB_ID));
            statement.execute("""
                    INSERT INTO public.review_job_script_run (job_id, attempt, practice_id, workspace_id,
                        practice_version_id, status, script_kind, stop_reason, calls, finished_at, error, duration_ms)
                    VALUES ('%s', 1, %d, %d, %d, 'FAILED', 'BUILTIN', 'ERROR',
                        '{"model": 3, "note": "LEARNER note",
                          "reviewSessions": {"modelCalls": 2, "evidenceRefusals": 1, "why": "LEARNER why"}}',
                        now(), 'LEARNER error', 10)
                    """.formatted(JOB_ID, ITEM_ID, ITEM_ID, ITEM_ID));
            // Model calls of the review job and of its practice script, which pass, and of a private conversation, a
            // workspace conversation and a mentor attempt, which never pass.
            statement.execute("""
                    INSERT INTO public.llm_usage_event (id, workspace_id, job_type, source_type, source_id,
                        source_attempt, model, input_tokens, output_tokens, cache_read_tokens, cache_write_tokens,
                        model_kind, call_state, started_at, occurred_at, call_failure, failed_at)
                    VALUES (gen_random_uuid(), %d, 'REVIEW', 'REVIEW_JOB', '%s', 1, 'LEARNER-model', 61000, 900,
                            40000, 5000, 'CHAT', 'ENDED', now() - interval '1 second', now(),
                            '{"kind": "upstream_status", "status": 529}', now()),
                           (gen_random_uuid(), %d, 'PRACTICE_SCRIPT', 'PRACTICE_SCRIPT_DECISION', '%s', 1,
                            'LEARNER-model', 300, 20, 0, 0, 'DECISION', 'ENDED', now() - interval '1 second', now(),
                            NULL, NULL),
                           (gen_random_uuid(), NULL, 'PERSONAL', 'PERSONAL_CONVERSATION', '%s', 0, 'LEARNER-model',
                            7000, 300, 0, 0, 'CHAT', 'ENDED', now() - interval '1 second', now(), NULL, NULL),
                           (gen_random_uuid(), %d, 'CONVERSATION', 'CONVERSATION_TURN', '%s', 0, 'LEARNER-model',
                            7000, 300, 0, 0, 'CHAT', 'ENDED', now() - interval '1 second', now(), NULL, NULL),
                           (gen_random_uuid(), %d, 'MENTOR', 'MENTOR_ATTEMPT', '%s', 0, 'LEARNER-model',
                            7000, 300, 0, 0, 'CHAT', 'ENDED', now() - interval '1 second', now(), NULL, NULL)
                    """.formatted(
                            ITEM_ID,
                            JOB_ID,
                            ITEM_ID,
                            JOB_ID,
                            PERSONAL_TURN_ID,
                            ITEM_ID,
                            CONVERSATION_TURN_ID,
                            ITEM_ID,
                            MENTOR_ATTEMPT_ID));
            // A composition basis whose paths and bytes name learner content: only class sizes may pass.
            statement.execute("""
                    INSERT INTO public.review_composition_basis (job_id, workspace_id, admission_attempt,
                        basis_digest, basis_version, copy_id, expires_at, copies, tools, payload)
                    VALUES ('%s', %d, 0, 'reader-probe', 1, gen_random_uuid(), now() + interval '1 day', '[]', '[]',
                        '{"meta": "LEARNER meta",
                          "files": {"INDEX.json": "QUJD", "INDEX.md": "QUJDRA==",
                                    "context/LEARNER-name.json": "TEVBUk5FUg==",
                                    "context/staged/LEARNER-cited.txt": "Y2l0ZWQ=",
                                    "inputs/practices/small-commits.md": "eA==", "inputs/history/a.json": "eQ==",
                                    "repos/reviewed/HEAD": "eg==", "LEARNER-other": "eg=="}}')
                    """.formatted(JOB_ID, ITEM_ID));
            statement.execute(
                    "INSERT INTO public.review_settings (workspace_id, version) VALUES (" + ITEM_ID + ", 42)");
            statement.execute(
                    "INSERT INTO public.feedback_settings (workspace_id, version, delivery_status, pause_count)"
                            + " VALUES (" + ITEM_ID + ", 0, 'PAUSED', 3)");
            // The user information of a URL can hold a credential: the host projection drops it.
            statement.execute("""
                    INSERT INTO public.llm_connection (id, slug, display_name, base_url, api_protocol, auth_mode,
                        api_key, enabled, created_at)
                    VALUES (917001, 'reader-probe', 'Probe', 'https://user:sk-reader-secret@API.Example.com:8443/v1',
                            'anthropic-messages', 'BEARER', 'sk-reader-secret', false, now()),
                           (917002, 'reader-probe-at', 'Probe', 'https://sk-reader@secret@api.example.org/v1',
                            'anthropic-messages', 'BEARER', 'sk-reader-secret', false, now()),
                           (917003, 'reader-probe-no-host', 'Probe', 'https://sk-reader-user@/v1',
                            'anthropic-messages', 'BEARER', 'sk-reader-secret', false, now())""");
            connection.commit();
        } catch (SQLException failure) {
            throw new IllegalStateException("Failed to set up the reader's database", failure);
        }
        ExecResult reader = runReader(lastDay(daysOfAccess), password);
        if (reader.getExitCode() != 0) {
            throw new IllegalStateException("database-reader.sql failed: " + reader.getStderr());
        }
        return database;
    }

    @Test
    void shouldReadAGrantedColumnWhenTheReaderLogsIn() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject("SELECT kind FROM public.item WHERE id = ?", String.class, ITEM_ID))
                    .isEqualTo("github.issue");
            assertThat(asReader.queryForObject(
                            "SELECT count(*) FROM public.agent_run WHERE state = 'QUEUED'", Long.class))
                    .isNotNull();
            assertThat(asReader.queryForList("SELECT * FROM diagnosis.review_occasions() WHERE event_id=?", JOB_ID))
                    .singleElement()
                    .satisfies(row -> assertThat(row)
                            .containsEntry("reason", "SOURCE_UNAVAILABLE")
                            .containsEntry("retry_at", Timestamp.from(Instant.parse("2026-01-02T00:05:00Z")))
                            .containsOnlyKeys(
                                    "workspace_id",
                                    "event_id",
                                    "state",
                                    "reason",
                                    "decided_at",
                                    "last_attempted_at",
                                    "retry_at"));
            // Judged outcomes by practice: the counts that show which practices rarely apply.
            assertThat(asReader.queryForList(
                            "SELECT practice_id FROM public.result WHERE outcome = 'DOES_NOT_APPLY'"
                                    + " AND recorded_at > now() - interval '7 days' GROUP BY practice_id",
                            Long.class))
                    .isNotNull();
        }
    }

    @Test
    void shouldReadCompositionTimesWithoutTheDigest() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var reader = jdbc(connection);
            assertThat(reader.queryForObject("""
                    SELECT r.public_review_at = '2026-01-01 10:00+00'
                       AND j.practice_page_prepared_at = '2026-01-01 10:01+00'
                       AND j.conversation_prepared_at = '2026-01-01 10:02+00'
                    FROM diagnosis.review_composition_times() j
                    JOIN diagnosis.review_composition_times() r USING (workspace_id, review_id)
                    WHERE j.job_id = ? AND r.job_id IS NULL
                    """, Boolean.class, JOB_ID)).isTrue();
            assertThat(reader.queryForList(
                            "SELECT * FROM diagnosis.review_composition_times() WHERE job_id = ?", JOB_ID))
                    .singleElement()
                    .satisfies(row -> assertThat(row)
                            .containsOnlyKeys(
                                    "workspace_id",
                                    "review_id",
                                    "job_id",
                                    "public_review_at",
                                    "practice_page_prepared_at",
                                    "conversation_prepared_at"));
            assertRefused(reader, "SELECT count(*) FROM public.composition_record", "42501");
        }
    }

    @Test
    void shouldReturnOnlyTheRunnerTimingsWhenTheReaderReadsAJobOutput() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var timing = jdbc(connection).queryForMap("""
                    SELECT end_event, end_reason, end_error, turns -> 0 ->> 'practiceSlug' AS practice,
                           (turns -> 0 ->> 'durationMs')::int AS duration_ms, (turns -> 0 ->> 'stoppedBy') AS stopped_by,
                           turns -> 0 -> 'modelFailures' = '{"TIMEOUT": 1}'::jsonb AS failures_by_kind,
                           (turns -> 0 ->> 'inputTokens')::int AS input_tokens,
                           (turns -> 0 ->> 'lastPromptTokens')::int AS last_prompt_tokens,
                           turns::text AS turns
                    FROM diagnosis.review_job_runner_timing() WHERE job_id = ?
                    """, JOB_ID);
            assertThat(timing)
                    .containsEntry("end_event", "review.failed")
                    .containsEntry("end_reason", "ceiling_before_start")
                    .containsKey("end_error")
                    .containsEntry("practice", "small-commits")
                    .containsEntry("duration_ms", 1200)
                    .containsEntry("stopped_by", "budget")
                    .containsEntry("failures_by_kind", true)
                    .containsEntry("input_tokens", 61000)
                    .containsEntry("last_prompt_tokens", 30500);
            // A free-text end error is dropped, not shortened.
            assertThat(timing.get("end_error")).isNull();
            assertThat(String.valueOf(timing.get("turns")))
                    .doesNotContain("LEARNER")
                    .doesNotContain("Reasons");
        }
    }

    @Test
    void shouldReturnAJobsLimitsAndAConnectionsHostWithoutItsCredential() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            var limits = asReader.queryForMap(
                    "SELECT review_session_limit::int AS sessions, timeout_seconds::int AS timeout"
                            + " FROM diagnosis.review_job_limits() WHERE job_id = ?",
                    JOB_ID);
            assertThat(limits).containsEntry("sessions", 6).containsEntry("timeout", 900);
            assertThat(asReader.queryForList(
                            "SELECT coalesce(host, 'none') FROM diagnosis.model_connection_hosts()"
                                    + " WHERE scope = 'instance' AND connection_id IN (917001, 917002, 917003)"
                                    + " ORDER BY connection_id",
                            String.class))
                    .containsExactly("api.example.com", "api.example.org", "none");
        }
    }

    /** The table has row-level security, so a grant on it would show the reader no row. */
    @Test
    void shouldReturnTheReviewVersionAndThePauseOfSending() throws SQLException {
        try (Connection connection = connect(asReader())) {
            assertThat(jdbc(connection)
                            .queryForMap(
                                    "SELECT delivery_status, pause_count FROM diagnosis.feedback_sending()"
                                            + " WHERE workspace_id = ?",
                                    ITEM_ID))
                    .containsEntry("delivery_status", "PAUSED")
                    .containsEntry("pause_count", 3L);
            assertThat(jdbc(connection)
                            .queryForMap("SELECT * FROM diagnosis.review_settings() WHERE workspace_id = ?", ITEM_ID))
                    .hasSize(2)
                    .containsEntry("version", 42L);
        }
    }

    /** A composition basis: its sizes by class of file pass, and no path or byte of its content. */
    @Test
    void shouldReturnOnlyTheSizesOfACompositionBasis() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            var sizes = asReader.queryForMap(
                    "SELECT *, payload_bytes > 0 AS stored FROM diagnosis.review_composition_basis_sizes()"
                            + " WHERE job_id = ?",
                    JOB_ID);
            assertThat(sizes)
                    .containsEntry("sealed", false)
                    .containsEntry("stored", true)
                    .containsEntry("files", 8L)
                    .containsEntry("manifest_bytes", 4L)
                    .containsEntry("index_bytes", 8L)
                    .containsEntry("context_bytes", 12L)
                    .containsEntry("cited_text_bytes", 8L)
                    .containsEntry("practice_bytes", 4L)
                    .containsEntry("history_bytes", 4L)
                    .containsEntry("checkout_bytes", 4L)
                    .containsEntry("other_bytes", 4L);
            assertThat(sizes.toString()).doesNotContain("LEARNER");
            assertRefused(asReader, "SELECT payload FROM public.review_composition_basis", "42501");
        }
    }

    /** A script run's calls: the counts by kind pass, and its text and error stay closed. */
    @Test
    void shouldReturnOnlyTheCountsOfAScriptRunsCalls() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject(
                            "SELECT calls = '{\"model\": 3, \"reviewSessions\": {\"modelCalls\": 2,"
                                    + " \"evidenceRefusals\": 1}}'::jsonb"
                                    + " FROM diagnosis.review_job_script_run_calls() WHERE job_id = ?",
                            Boolean.class,
                            JOB_ID))
                    .isTrue();
            assertThat(asReader.queryForObject(
                            "SELECT stop_reason FROM public.review_job_script_run WHERE job_id = ?",
                            String.class,
                            JOB_ID))
                    .isEqualTo("ERROR");
            assertRefused(asReader, "SELECT error FROM public.review_job_script_run", "42501");
            assertRefused(asReader, "SELECT calls FROM public.review_job_script_run", "42501");
        }
    }

    /**
     * The model calls of review jobs and their practice scripts: the reader gets their token counts and closed failure
     * codes. The calls of conversations and mentor attempts never pass, and the table itself stays closed.
     */
    @Test
    void shouldReturnOnlyTheModelCallsOfReviewJobs() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            var call = asReader.queryForMap("""
                    SELECT job_attempt, input_tokens, cache_write_tokens, cache_read_tokens, output_tokens,
                           failure_kind, failure_status
                    FROM diagnosis.review_job_llm_calls() WHERE job_id = ? AND source_type = 'REVIEW_JOB'
                    """, JOB_ID);
            assertThat(call)
                    .containsEntry("job_attempt", 1)
                    .containsEntry("input_tokens", 61000L)
                    .containsEntry("cache_write_tokens", 5000L)
                    .containsEntry("cache_read_tokens", 40000L)
                    .containsEntry("output_tokens", 900L)
                    .containsEntry("failure_kind", "upstream_status")
                    .containsEntry("failure_status", 529);
            assertThat(asReader.queryForList(
                            "SELECT source_type || '/' || input_tokens FROM diagnosis.review_job_llm_calls()"
                                    + " WHERE job_id = ? ORDER BY source_type",
                            String.class,
                            JOB_ID))
                    .containsExactly("PRACTICE_SCRIPT_DECISION/300", "REVIEW_JOB/61000");
            assertThat(asReader.queryForObject(
                            "SELECT count(*) FROM diagnosis.review_job_llm_calls(now() - interval '1 year')"
                                    + " WHERE job_id IN (?, ?, ?) OR source_type NOT IN ('REVIEW_JOB',"
                                    + " 'PRACTICE_SCRIPT_DECISION', 'PRACTICE_SCRIPT_EMBEDDING', 'PRACTICE_SCRIPT_RERANKING')",
                            Long.class,
                            PERSONAL_TURN_ID,
                            CONVERSATION_TURN_ID,
                            MENTOR_ATTEMPT_ID))
                    .isZero();
            for (String column : List.of("input_tokens", "source_type", "model", "cost_usd", "payer_account_id")) {
                assertRefused(asReader, "SELECT " + column + " FROM public.llm_usage_event", "42501");
            }
        }
    }

    /** The functions read rows as their owner: no other login may call them, not even the application's. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT * FROM diagnosis.review_job_runner_timing()",
                "SELECT * FROM diagnosis.review_job_limits()",
                "SELECT * FROM diagnosis.review_job_script_run_calls()",
                "SELECT * FROM diagnosis.review_job_llm_calls()",
                "SELECT * FROM diagnosis.review_composition_basis_sizes()",
                "SELECT * FROM diagnosis.review_occasions()",
                "SELECT * FROM diagnosis.review_composition_times()",
                "SELECT * FROM diagnosis.model_connection_hosts()",
                "SELECT * FROM diagnosis.feedback_sending()",
                "SELECT * FROM diagnosis.review_settings()",
            })
    void shouldRefuseAnotherLoginWhenItCallsADiagnosisFunction(String statement) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(INSTALLED))) {
            assertRefused(jdbc(connection), statement, "42501");
        }
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            // Neither PUBLIC nor the application holds EXECUTE, even where it could use the schema.
            assertThat(asSuperuser.queryForObject("""
                            SELECT count(*) FROM pg_proc p
                            JOIN pg_namespace n ON n.oid = p.pronamespace
                            LEFT JOIN LATERAL aclexplode(p.proacl) AS acl ON true
                            WHERE n.nspname = 'diagnosis'
                              AND (p.proacl IS NULL OR acl.grantee = 0
                                   OR has_function_privilege('hephaestus_app', p.oid, 'EXECUTE'))
                            """, Long.class)).isZero();
            assertThat(asSuperuser.queryForList("""
                            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                            WHERE n.nspname = 'diagnosis'
                              AND has_function_privilege('hephaestus_reader', p.oid, 'EXECUTE')
                            ORDER BY p.proname
                            """, String.class))
                    .containsExactly(
                            "feedback_sending",
                            "model_connection_hosts",
                            "review_composition_basis_sizes",
                            "review_composition_times",
                            "review_job_limits",
                            "review_job_llm_calls",
                            "review_job_runner_timing",
                            "review_job_script_run_calls",
                            "review_occasions",
                            "review_settings");
            assertThat(asSuperuser.queryForList("""
                            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                            WHERE n.nspname = 'diagnosis'
                              AND NOT 'search_path=pg_catalog, pg_temp' = ANY (coalesce(p.proconfig, '{}'))
                            """, String.class)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT path FROM public.item",
                "SELECT output FROM public.review_job",
                "SELECT config_snapshot FROM public.review_job",
                "SELECT diagnosis.code('\"text\"'::jsonb)",
                "SELECT * FROM public.item",
                "SELECT error_message FROM public.review_job",
                "SELECT input FROM public.review_job",
                "SELECT checks FROM public.review",
                "SELECT detail FROM public.review_item",
                "SELECT api_key FROM public.workspace_llm_connection",
                "SELECT base_url FROM public.llm_connection",
                "SELECT title FROM public.issue",
                "SELECT summary FROM public.result",
                "SELECT evidence FROM public.result",
                "SELECT person_account_id FROM public.result",
                "SELECT body FROM public.feedback",
                "SELECT count(*) FROM public.personal_goal",
                "SELECT count(*) FROM public.account_export",
                "SELECT count(*) FROM public.mentor_owner",
                "SELECT count(*) FROM public.account",
            })
    void shouldRefuseTheReaderWhenItReadsAColumnOutsideTheAllowlist(String statement) throws SQLException {
        try (Connection connection = connect(asReader())) {
            assertRefused(jdbc(connection), statement, "42501");
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "INSERT INTO public.item (workspace_id, kind, source_id) VALUES (1, 'github.issue', 43)",
                "UPDATE public.item SET removed_at = now() WHERE id = 917001",
                "DELETE FROM public.item WHERE id = 917001",
                "TRUNCATE public.item",
                "CREATE TABLE public.reader_probe (id bigint)",
                "CREATE TEMPORARY TABLE reader_probe (id bigint)",
            })
    void shouldRefuseTheReaderWhenItWritesEvenAfterItLeavesReadOnlyTransactions(String statement) throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject("SHOW transaction_read_only", String.class))
                    .isEqualTo("on");
            // The session setting is a guard rail that the role can change; the grants alone keep it from writing.
            asReader.execute("SET default_transaction_read_only = off");
            assertRefused(asReader, statement, "42501");
        }
        try (Connection connection = connect(INSTALLED)) {
            assertThat(jdbc(connection)
                            .queryForObject(
                                    "SELECT removed_at IS NULL FROM public.item WHERE id = ?", Boolean.class, ITEM_ID))
                    .isTrue();
        }
    }

    @Test
    void shouldGiveTheReaderNoAttributeAndAnExpiringAuditedLoginWhenTheScriptRuns() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            assertThat(asSuperuser.queryForObject("""
                            SELECT NOT (rolsuper OR rolbypassrls OR rolcreaterole OR rolcreatedb OR rolreplication
                                        OR rolinherit)
                                   AND rolcanlogin AND rolconnlimit = 2
                                   AND rolvaliduntil = (?::date + 1)::timestamp AT TIME ZONE 'UTC'
                            FROM pg_roles WHERE rolname = 'hephaestus_reader'
                            """, Boolean.class, lastDay(daysOfAccess)))
                    .isTrue();
            assertThat(asSuperuser.queryForObject(
                            "SELECT count(*) FROM pg_auth_members WHERE member = 'hephaestus_reader'::regrole",
                            Long.class))
                    .isZero();
        }
        String canary = "reader-canary-" + UUID.randomUUID();
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            assertThat(asReader.queryForObject("SHOW statement_timeout", String.class))
                    .isEqualTo("30s");
            asReader.queryForObject("SELECT count(*) FROM public.item WHERE kind = '" + canary + "'", Long.class);
        }
        // log_statement = all for this role: every statement of the reader reaches the server log. The container's
        // log stream is read asynchronously, so the line can arrive a moment after the query returns.
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(PostgreSQLTestContainer.getLogs()).contains(canary));
    }

    @Test
    void shouldSetANewPasswordAndLastDayWhenTheScriptRunsAgain() throws SQLException {
        String previous = password;
        String next = "reader-" + UUID.randomUUID();
        int nextDays = daysOfAccess + 1;
        ExecResult again = runReader(lastDay(nextDays), next);
        assertThat(again.getExitCode()).as(again.getStderr()).isZero();
        password = next;
        daysOfAccess = nextDays;

        try (Connection connection = connect(INSTALLED)) {
            assertThat(jdbc(connection)
                            .queryForObject(
                                    "SELECT rolvaliduntil = (?::date + 1)::timestamp AT TIME ZONE 'UTC'"
                                            + " FROM pg_roles WHERE rolname = 'hephaestus_reader'",
                                    Boolean.class,
                                    lastDay(nextDays)))
                    .isTrue();
        }

        assertThatThrownBy(() -> connect(new TestDatabase(INSTALLED.jdbcUrl(), READER, previous)))
                .isInstanceOfSatisfying(
                        SQLException.class,
                        refused -> assertThat(refused.getSQLState()).isEqualTo("28P01"));
        try (Connection connection = connect(asReader())) {
            assertThat(jdbc(connection).queryForObject("SELECT current_user", String.class))
                    .isEqualTo(READER);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "yesterday", "in-40-days", "not-a-date"})
    void shouldRefuseALastDayThatIsMissingPastOrTooFarAhead(String day) {
        ExecResult refused = switch (day) {
            case "missing" ->
                PostgreSQLTestContainer.execShell(
                        "sh /tmp/chart-files/database-reader.sh",
                        Map.of("DATABASE_READER_PASSWORD", "reader-" + UUID.randomUUID()));
            case "yesterday" -> runReader(lastDay(-1), "reader-" + UUID.randomUUID());
            case "in-40-days" -> runReader(lastDay(40), "reader-" + UUID.randomUUID());
            default -> runReader("2026-13-45", "reader-" + UUID.randomUUID());
        };
        assertThat(refused.getExitCode()).isNotZero();
        assertReaderUnchanged();
    }

    @Test
    void shouldStopWhenPublicWidensTheReaderBeyondItsAllowlist() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("GRANT SELECT ON public.item TO PUBLIC");
            try {
                ExecResult refused = runReader(lastDay(7), "reader-" + UUID.randomUUID());
                assertThat(refused.getExitCode()).isNotZero();
                assertThat(refused.getStderr()).contains("SELECT on item.path");
            } finally {
                asSuperuser.execute("REVOKE SELECT ON public.item FROM PUBLIC");
            }
        }
        assertReaderUnchanged();
    }

    @Test
    void shouldStopWhenTheReaderHasAnAttributeThatEscapesAGrant() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("ALTER ROLE hephaestus_reader BYPASSRLS");
            try {
                ExecResult refused = runReader(lastDay(7), "reader-" + UUID.randomUUID());
                assertThat(refused.getExitCode()).isNotZero();
                assertThat(refused.getStderr()).contains("hephaestus_reader must hold no role attribute");
            } finally {
                asSuperuser.execute("ALTER ROLE hephaestus_reader NOBYPASSRLS");
            }
        }
    }

    @Test
    void shouldRefuseToRunWithoutTheQuietSettings() {
        var alone = PostgreSQLTestContainer.runChartSqlAs(
                DATABASE,
                PostgreSQLTestContainer.administrator().username(),
                Map.of("DATABASE_READER_PASSWORD", "reader-" + UUID.randomUUID()),
                List.of("database-reader.sql"));
        assertThat(alone.getExitCode()).isNotZero();
        assertThat(alone.getStderr()).contains("run database-quiet.sql first");
    }

    /** The script hands psql the verifier alone: the process that talks to PostgreSQL never holds the password. */
    @Test
    void shouldGivePsqlNoPasswordWhenTheScriptRuns() {
        String shimDirectory = "/tmp/no-password-psql-" + UUID.randomUUID();
        String shim = "mkdir -p " + shimDirectory + " && printf '#!/bin/sh\\nenv\\n' > " + shimDirectory
                + "/psql && chmod +x " + shimDirectory + "/psql && PATH=" + shimDirectory + ":$PATH ";
        String secret = "reader-" + UUID.randomUUID();
        var result = PostgreSQLTestContainer.execShell(
                shim + "sh /tmp/chart-files/database-reader.sh " + lastDay(7),
                Map.of("DATABASE_READER_PASSWORD", secret));
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        assertThat(result.getStdout())
                .contains("DATABASE_READER_VERIFIER=SCRAM-SHA-256$4096:")
                .doesNotContain("DATABASE_READER_PASSWORD=")
                .doesNotContain(secret);
    }

    /** A refused run rolls back: the reader keeps its password and its last day. */
    private static void assertReaderUnchanged() {
        try (Connection connection = connect(asReader())) {
            assertThat(jdbc(connection).queryForObject("SELECT current_user", String.class))
                    .isEqualTo(READER);
        } catch (SQLException failure) {
            throw new AssertionError("The reader could not log in after a refused run", failure);
        }
    }

    private static void assertRefused(JdbcTemplate jdbc, String statement, String sqlState) {
        assertThatThrownBy(() -> jdbc.execute(statement))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        refused -> assertThat(refused.getSQLState()).isEqualTo(sqlState));
    }

    private static ExecResult runReader(String lastDay, String readerPassword) {
        return PostgreSQLTestContainer.runDatabaseReaderAs(
                DATABASE,
                PostgreSQLTestContainer.administrator().username(),
                lastDay,
                Map.of("DATABASE_READER_PASSWORD", readerPassword));
    }

    private static String lastDay(int daysFromToday) {
        return LocalDate.now(ZoneOffset.UTC).plusDays(daysFromToday).toString();
    }

    private static TestDatabase asReader() {
        return new TestDatabase(INSTALLED.jdbcUrl(), READER, password);
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
