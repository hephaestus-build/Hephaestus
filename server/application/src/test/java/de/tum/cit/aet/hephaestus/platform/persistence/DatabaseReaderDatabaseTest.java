package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * queue through views. It cannot read the underlying tables or write to them.
 */
@Tag("database")
class DatabaseReaderDatabaseTest {

    private static final String DATABASE = "hephaestus_reader_installed";
    private static final String READER = "hephaestus_reader";
    private static final long WORKSPACE = 978_001L;
    private static final long ITEM_ID = 978_006L;
    private static final UUID JOB_ID = UUID.randomUUID();
    private static final UUID PERSONAL_TURN_ID = UUID.randomUUID();
    private static final UUID CONVERSATION_TURN_ID = UUID.randomUUID();
    private static final UUID MENTOR_ATTEMPT_ID = UUID.randomUUID();

    /** The reader's current password and last day: a test that runs the script again sets new ones. */
    private static String password = "reader-" + UUID.randomUUID();

    private static int daysOfAccess = 7;

    /** A migrated database with the roles of the chart and the rows that the reader may partly read. */
    private static final TestDatabase INSTALLED = install();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createMigratedDatabase(DATABASE);
        PostgreSQLTestContainer.applyDatabaseRoles(DATABASE);
        NativeOrganization.seedWork(database);
        try (Connection connection = connect(NativeOrganization.bind(database));
                Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            // The review and model calls below refer to jobs outside this sample.
            statement.execute("SET LOCAL session_replication_role = replica");
            statement.execute("""
                    INSERT INTO public.review_occasion (id,workspace_id,item_id,event_id,name,occurred_at,state,reason,decided_at,
                        retry_at,waiting_since,source_unavailable)
                    VALUES ('%s',%d,%d,'%s','github.pull_request.opened',now(),'WAITING','QUIET_WINDOW',now(),
                        '2026-01-02T00:05:00Z',now(),true)
                    """.formatted(JOB_ID, WORKSPACE, ITEM_ID, JOB_ID));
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
                            WORKSPACE,
                            JOB_ID,
                            WORKSPACE,
                            JOB_ID,
                            PERSONAL_TURN_ID,
                            WORKSPACE,
                            CONVERSATION_TURN_ID,
                            WORKSPACE,
                            MENTOR_ATTEMPT_ID));
            statement.execute(
                    "INSERT INTO public.review_settings (workspace_id, version) VALUES (" + WORKSPACE + ", 42)");
            statement.execute(
                    "INSERT INTO public.feedback_settings (workspace_id, version, delivery_status, pause_count)"
                            + " VALUES (" + WORKSPACE + ", 0, 'PAUSED', 3)");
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
            statement.execute("""
                    INSERT INTO public.practice (id, workspace_id, slug, kind, current_version_id)
                    VALUES (11, %d, 'first', 'change', 111), (22, %d, 'second', 'change', 222)
                    """.formatted(WORKSPACE, WORKSPACE));
            statement.execute(
                    "UPDATE public.llm_usage_event SET practice_id=11 WHERE source_type='REVIEW_JOB' AND source_id='"
                            + JOB_ID + "'");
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
            assertThat(asReader.queryForObject(
                            "SELECT kind FROM diagnosis.item WHERE organization_id=978000 AND id = ?",
                            String.class,
                            ITEM_ID))
                    .isEqualTo("github.pull_request");
            assertThat(asReader.queryForList("SELECT id, state, merged_at FROM diagnosis.github_pull_request UNION ALL"
                            + " SELECT id, state, merged_at FROM diagnosis.gitlab_merge_request"))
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
                            "SELECT practice_id FROM diagnosis.review_check WHERE outcome = 'DOES_NOT_APPLY'"
                                    + " AND recorded_at > now() - interval '7 days' GROUP BY practice_id",
                            Long.class))
                    .isNotNull();
        }
    }

    @Test
    void shouldReturnAConnectionsHostWithoutItsCredential() throws SQLException {
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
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
                                    WORKSPACE))
                    .containsEntry("delivery_status", "PAUSED")
                    .containsEntry("pause_count", 3L);
            assertThat(jdbc(connection)
                            .queryForMap("SELECT * FROM diagnosis.review_settings() WHERE workspace_id = ?", WORKSPACE))
                    .hasSize(2)
                    .containsEntry("version", 42L);
        }
    }

    /**
     * The model calls of review jobs and their practice scripts: the reader gets their token counts and closed failure
     * codes. The calls of conversations and mentor attempts never pass, and the table itself stays closed.
     */
    @Test
    void shouldReturnOnlyTheModelCallsOfReviewJobs() throws SQLException {
        // With foreign keys active, deleting a practice must leave its id on the call.
        try (Connection owner = connect(INSTALLED)) {
            assertThat(jdbc(owner).update("DELETE FROM public.practice WHERE workspace_id = ? AND id = 11", WORKSPACE))
                    .isOne();
        }
        try (Connection connection = connect(asReader())) {
            var asReader = jdbc(connection);
            var call = asReader.queryForMap("""
                    SELECT job_attempt, input_tokens, cache_write_tokens, cache_read_tokens, output_tokens,
                           failure_kind, failure_status, practice_id
                    FROM diagnosis.review_job_llm_calls() WHERE job_id = ? AND source_type = 'REVIEW_JOB'
                    """, JOB_ID);
            assertThat(call)
                    .containsEntry("job_attempt", 1)
                    .containsEntry("practice_id", 11L)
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
                "SELECT * FROM diagnosis.item",
                "SELECT * FROM diagnosis.review_job_llm_calls()",
                "SELECT * FROM diagnosis.review_occasions()",
                "SELECT * FROM diagnosis.model_connection_hosts()",
                "SELECT * FROM diagnosis.feedback_sending()",
                "SELECT * FROM diagnosis.review_settings()",
            })
    void shouldRefuseAnotherLoginWhenItReadsDiagnosisData(String statement) throws SQLException {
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
                            "review_job_llm_calls",
                            "review_occasions",
                            "review_settings");
            assertThat(asSuperuser.queryForList("""
                            SELECT p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                            WHERE n.nspname = 'diagnosis'
                              AND NOT 'search_path=pg_catalog, pg_temp' = ANY (coalesce(p.proconfig, '{}'))
                            """, String.class)).isEmpty();
        }
    }

    @Test
    void shouldExposeExactlyTheAllowedColumnsThroughProtectedViewsAndNoBaseTable() throws SQLException, IOException {
        var script = Files.readString(
                Path.of(System.getProperty("basedir", "."), "../../deploy/chart/hephaestus/files/database-reader.sql"));
        var allowed =
                script.substring(script.indexOf("$allowed$") + "$allowed$".length(), script.lastIndexOf("$allowed$"));
        try (var connection = connect(asReader())) {
            var reader = jdbc(connection);
            assertThat(reader.queryForList("""
                SELECT c.oid::regclass::text FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE c.relkind IN ('r','p','m','f','v')
                  AND n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%'
                  AND has_any_column_privilege(c.oid, 'SELECT')
                  AND NOT (n.nspname='diagnosis' AND c.relkind='v' AND c.relowner='hephaestus_owner'::regrole
                           AND coalesce('security_barrier=true' = ANY(c.reloptions), false))
                """, String.class)).isEmpty();
            assertThat(reader.queryForList("""
                WITH expected AS (
                    SELECT replace(key,'.','_') AS name, jsonb_array_elements_text(value || '["organization_id"]'::jsonb) AS field
                    FROM jsonb_each(?::jsonb)
                ), exposed AS (
                    SELECT c.relname::text AS name, a.attname::text AS field
                    FROM pg_class c JOIN pg_attribute a ON c.oid=a.attrelid
                    WHERE c.relnamespace='diagnosis'::regnamespace AND a.attnum>0 AND NOT a.attisdropped
                      AND has_column_privilege(c.oid, a.attnum, 'SELECT')
                )
                (SELECT * FROM expected EXCEPT SELECT * FROM exposed)
                UNION ALL (SELECT * FROM exposed EXCEPT SELECT * FROM expected)
                """, allowed)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "SELECT diagnosis.code('\"text\"'::jsonb)",
                "SELECT * FROM public.review_item",
                "SELECT id FROM public.item",
                "SELECT outcome FROM public.review_check",
                "SELECT checks FROM public.review",
                "SELECT detail FROM public.review_item",
                "SELECT api_key FROM public.workspace_llm_connection",
                "SELECT base_url FROM public.llm_connection",
                "SELECT title FROM github.issue",
                "SELECT body FROM github.pull_request",
                "SELECT description FROM gitlab.merge_request",
                "SELECT count(*) FROM gitlab.note",
                "SELECT summary FROM public.review_check",
                "SELECT warrants FROM public.review_check",
                "SELECT about_account_id FROM public.review_check",
                "SELECT count(*) FROM public.finding",
                "SELECT count(*) FROM public.evidence",
                "SELECT body FROM public.feedback",
                "SELECT count(*) FROM public.learning_goal",
                "SELECT count(*) FROM public.account_export",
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
                "INSERT INTO public.item (workspace_id,kind,source_tool,server_id,native_id) VALUES (978001,'github.issue','GITHUB',978007,'43')",
                "UPDATE public.item SET removed_at = now() WHERE id = 978006",
                "DELETE FROM public.item WHERE id = 978006",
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
            asReader.queryForObject("SELECT count(*) FROM diagnosis.item WHERE kind = '" + canary + "'", Long.class);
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
        // A grant of an earlier release that moved with its table: the next setup takes it back.
        try (Connection connection = connect(INSTALLED)) {
            jdbc(connection).execute("GRANT SELECT (title) ON github.issue TO hephaestus_reader");
        }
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
            asSuperuser.execute("GRANT SELECT ON public.review_item TO PUBLIC");
            try {
                ExecResult refused = runReader(lastDay(7), "reader-" + UUID.randomUUID());
                assertThat(refused.getExitCode()).isNotZero();
                assertThat(refused.getStderr()).contains("SELECT on review_item.detail");
            } finally {
                asSuperuser.execute("REVOKE SELECT ON public.review_item FROM PUBLIC");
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
        var probe = PostgreSQLTestContainer.execShell(
                shim + "sh /tmp/chart-files/database-reader.sh " + lastDay(7),
                Map.of("DATABASE_READER_PASSWORD", secret));
        assertThat(probe.getExitCode()).as(probe.getStderr()).isZero();
        assertThat(probe.getStdout())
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
