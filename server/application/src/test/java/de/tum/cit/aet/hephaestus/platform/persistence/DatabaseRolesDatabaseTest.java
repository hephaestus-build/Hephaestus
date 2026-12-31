package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The roles of the chart's {@code files/database-roles.sql}: the owner migrates, and the application role reads and
 * writes rows, owns nothing and holds no attribute that escapes a grant.
 */
@Tag("database")
class DatabaseRolesDatabaseTest {

    private static final String IDENTIFIER = "(?:\"[\\w$]+\"|[a-z_][\\w$]*)";
    private static final Pattern COMMENTS_AND_STRINGS =
            Pattern.compile("--[^\\n]*|/\\*.*?\\*/|'(?:''|[^'])*'", Pattern.DOTALL);
    private static final Pattern RELATION_REFERENCE =
            Pattern.compile("(?i)(?:\\b(?:FROM|JOIN|INTO|UPDATE|USING|TRUNCATE|TABLE)\\s+|,\\s*)"
                    + "(?:ONLY\\s+)?(?:\\(\\s*)*(" + IDENTIFIER + ")(?![\\w$\"]|\\s*\\.)"
                    + "|(?<![.\\w$\"])(" + IDENTIFIER + ")\\s*%\\s*ROWTYPE\\b");

    /** A fresh install: the roles first, then the owner migrates the empty database. */
    private static final TestDatabase INSTALLED = install();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_roles_installed");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_installed");
        // Model the old database grants so the migration must revoke them even without another role setup.
        try (Connection connection = connect(database)) {
            jdbc(connection)
                    .execute("GRANT TEMPORARY ON DATABASE hephaestus_roles_installed TO PUBLIC, hephaestus_app");
        } catch (SQLException failure) {
            throw new IllegalStateException("Failed to set up the database role grants", failure);
        }
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        return database;
    }

    @Test
    void shouldGiveNeitherRoleAnAttributeThatEscapesAGrantWhenTheRolesAreSetUp() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            List<@Nullable String> escapes = jdbc(connection).queryForList("""
                            SELECT rolname FROM pg_roles
                            WHERE rolname IN ('hephaestus_owner', 'hephaestus_app')
                              AND (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls)
                            """, String.class);
            assertThat(escapes).isEmpty();
            assertThat(jdbc(connection)
                            .queryForObject(
                                    "SELECT pg_has_role('hephaestus_app', 'hephaestus_owner', 'MEMBER')",
                                    Boolean.class))
                    .isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "CREATE TABLE public.role_probe (id bigint)",
                "CREATE TEMPORARY TABLE role_probe (id bigint)",
                "CREATE SCHEMA role_probe",
                "ALTER TABLE public.workspace ADD COLUMN role_probe bigint",
                "CREATE INDEX role_probe ON public.workspace (id)",
                "DROP TABLE public.workspace",
                "TRUNCATE public.workspace",
                "CREATE FUNCTION public.role_probe() RETURNS int LANGUAGE sql AS 'SELECT 1'",
                "CALL partman.run_maintenance_proc()",
                "SELECT rolpassword FROM pg_authid",
                "ALTER ROLE hephaestus_app BYPASSRLS",
            })
    void shouldRefuseTheApplicationRoleWhenItChangesTheSchemaOrReadsTheRoleCatalog(String statement)
            throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(INSTALLED))) {
            assertThatThrownBy(() -> jdbc(connection).execute(statement))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            refused -> assertThat(refused.getSQLState()).isEqualTo("42501"));
        }
    }

    @Test
    void shouldHoldTheApplicationRoleToRowLevelSecurityWhenATableEnablesIt() throws SQLException {
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
            var asOwner = jdbc(owner);
            asOwner.execute("CREATE TABLE public.role_probe_rls (id bigint PRIMARY KEY, visible boolean NOT NULL)");
            asOwner.execute("ALTER TABLE public.role_probe_rls ENABLE ROW LEVEL SECURITY");
            asOwner.execute("CREATE POLICY visible_rows ON public.role_probe_rls USING (visible)");
            asOwner.execute("INSERT INTO public.role_probe_rls VALUES (1, true), (2, false)");
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(INSTALLED))) {
            var asApplication = jdbc(connection);
            // The owner's default privileges gave the application role this new table's rows.
            assertThat(asApplication.queryForList("SELECT id FROM public.role_probe_rls", Long.class))
                    .containsExactly(1L);
            asApplication.execute("SET row_security = off");
            assertThatThrownBy(() -> asApplication.queryForList("SELECT id FROM public.role_probe_rls", Long.class))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            refused -> assertThat(refused.getSQLState()).isEqualTo("42501"));
        }
    }

    @Test
    void shouldRevokeTemporaryTableCreationFromPublicAndTheHephaestusRoles() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            assertNoTemporaryGrants(jdbc(connection));
        }
    }

    private static void assertNoTemporaryGrants(JdbcTemplate database) {
        assertThat(database.queryForList("""
                SELECT r.rolname FROM pg_roles r
                WHERE r.rolname IN ('hephaestus_owner', 'hephaestus_app', 'hephaestus_backup_reporter', 'hephaestus_monitor')
                  AND has_database_privilege(r.oid, current_database(), 'TEMPORARY')
                """, String.class)).isEmpty();
        assertNoPublicTemporaryGrant(database);
    }

    private static void assertNoPublicTemporaryGrant(JdbcTemplate database) {
        assertThat(database.queryForObject("""
                SELECT EXISTS (
                    SELECT FROM pg_database d, LATERAL aclexplode(coalesce(d.datacl, acldefault('d', d.datdba))) a
                    WHERE d.datname = current_database() AND a.grantee = 0 AND a.privilege_type = 'TEMPORARY'
                )
                """, Boolean.class)).isFalse();
    }

    /**
     * The application can SET ROLE to a role whose INHERIT membership holds TEMPORARY. Each kind of membership alone
     * gives nothing, so only a walk that follows SET and then INHERIT finds the grant. The installation stops while the
     * path remains, and runs once the grant is gone.
     */
    @Test
    void shouldRefuseATemporaryGrantInheritedByARoleTheApplicationCanAssume() throws Exception {
        String name = "hephaestus_roles_temp_inherited";
        TestDatabase database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        TestDatabase owner = PostgreSQLTestContainer.asOwner(database);

        try (Connection administrator = connect(database)) {
            var grants = jdbc(administrator);
            grants.execute("CREATE ROLE roles_temp_switch");
            grants.execute("CREATE ROLE roles_temp_inherited");
            try {
                grants.execute("GRANT TEMPORARY ON DATABASE hephaestus_roles_temp_inherited TO roles_temp_inherited");
                grants.execute("GRANT roles_temp_inherited TO roles_temp_switch WITH INHERIT TRUE, SET FALSE");
                grants.execute("GRANT roles_temp_switch TO hephaestus_app WITH INHERIT FALSE, SET TRUE");
                try (Connection application = connect(PostgreSQLTestContainer.asApplication(database))) {
                    var app = jdbc(application);
                    assertThat(app.queryForObject(
                                    "SELECT has_database_privilege(current_user, current_database(), 'TEMPORARY')",
                                    Boolean.class))
                            .as("the application itself inherits nothing")
                            .isFalse();
                    app.execute("SET ROLE roles_temp_switch");
                    assertThat(app.queryForObject(
                                    "SELECT has_database_privilege(current_user, current_database(), 'TEMPORARY')",
                                    Boolean.class))
                            .as("the role it can assume inherits TEMPORARY")
                            .isTrue();
                }
                assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "dev,prod"))
                        .hasStackTraceContaining("Hephaestus database roles still have the TEMPORARY privilege");

                grants.execute(
                        "REVOKE TEMPORARY ON DATABASE hephaestus_roles_temp_inherited FROM roles_temp_inherited");
                PostgreSQLTestContainer.migrateDatabase(owner, "dev,prod");
                assertNoTemporaryGrants(grants);
            } finally {
                grants.execute(
                        "REVOKE TEMPORARY ON DATABASE hephaestus_roles_temp_inherited FROM roles_temp_inherited");
                grants.execute("DROP ROLE roles_temp_switch, roles_temp_inherited");
            }
        }
    }

    @Test
    void shouldQualifyRelationReferencesInPublicRoutines() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            assertThat(unqualifiedPublicRoutineReferences(jdbc(connection))).isEmpty();
        }
    }

    @Test
    void shouldReportUnqualifiedRelationsInBothDefinerAndInvokerRoutines() throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
            connection.setAutoCommit(false);
            try {
                var database = jdbc(connection);
                database.execute("""
                    CREATE FUNCTION public.qualification_definer_probe() RETURNS void
                    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, pg_temp
                    AS $$ BEGIN PERFORM FROM workspace; END; $$
                    """);
                database.execute("""
                    CREATE FUNCTION public.qualification_invoker_probe() RETURNS void
                    LANGUAGE plpgsql SECURITY INVOKER
                    AS $$ BEGIN PERFORM FROM workspace; END; $$
                    """);
                assertThat(unqualifiedPublicRoutineReferences(database))
                        .containsExactlyInAnyOrder(
                                "public.qualification_definer_probe(): workspace",
                                "public.qualification_invoker_probe(): workspace");
            } finally {
                connection.rollback();
            }
        }
    }

    private static List<String> unqualifiedPublicRoutineReferences(JdbcTemplate database) {
        Set<String> relations = Set.copyOf(
                database.query("""
            SELECT DISTINCT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE (n.nspname IN ('pg_catalog', 'partman') OR n.oid IN""" + OwnSchemas.OIDS + """
            ) AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
            """, (row, _) -> Objects.requireNonNull(row.getString(1))));
        return database
                .query("""
            SELECT format('%I.%I(%s)', n.nspname, p.proname, pg_get_function_identity_arguments(p.oid)), p.prosrc
            FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
            WHERE n.oid IN""" + OwnSchemas.OIDS + """
            AND p.prokind IN ('f', 'p')
              AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                              AND d.objid = p.oid AND d.deptype = 'e')
            ORDER BY 1
            """, (row, _) -> {
                    String routine = row.getString(1);
                    return unqualifiedRelations(Objects.requireNonNull(row.getString(2)), relations).stream()
                            .map(relation -> routine + ": " + relation)
                            .toList();
                })
                .stream()
                .flatMap(List::stream)
                .toList();
    }

    @Test
    void shouldRecognizeUnqualifiedRelationsThroughAliasesAndRowTypes() {
        assertThat(unqualifiedRelations("""
            DECLARE selected review%ROWTYPE; existing public.workspace%ROWTYPE;
            BEGIN
                SELECT * FROM ONLY /* comment */ "workspace" w, account a JOIN public.review r ON true;
                RAISE NOTICE 'from workspace';
            END
            """, Set.of("workspace", "account", "review")))
                .containsExactly("review", "workspace", "account");
    }

    private static List<String> unqualifiedRelations(String body, Set<String> relations) {
        // Compare SQL relation tokens to the migrated catalog so CTEs and set-returning functions are not tables.
        return RELATION_REFERENCE
                .matcher(COMMENTS_AND_STRINGS.matcher(body).replaceAll(" "))
                .results()
                .map(match -> match.group(1) == null ? match.group(2) : match.group(1))
                .map(identifier -> identifier.startsWith("\"")
                        ? identifier.substring(1, identifier.length() - 1)
                        : identifier.toLowerCase(Locale.ROOT))
                .filter(relations::contains)
                .distinct()
                .toList();
    }

    @Test
    void shouldLetTheApplicationRoleUseRowsAndKeepPartitionsWhenTheOwnerMigrated() throws SQLException {
        assertApplicationWorks(INSTALLED);
    }

    @Test
    void shouldRecordModelChargesWithoutExecuteGrantsWhenTheRolesAreSetUpAgain() throws SQLException {
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_installed");

        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(INSTALLED))) {
            var application = jdbc(connection);
            assertThat(application.queryForList("""
                    SELECT routine FROM (VALUES ('public.llm_record_charges()'), ('public.llm_adjust_charges()')) names(routine)
                    WHERE has_function_privilege(current_user, routine, 'EXECUTE')
                    ORDER BY routine
                    """, String.class))
                    .as("model charge routines executable by the application role")
                    .isEmpty();

            connection.setAutoCommit(false);
            try {
                String balance = """
                        SELECT CASE WHEN month_start = date_trunc('month', clock_timestamp() AT TIME ZONE 'UTC')::date
                                    THEN confirmed_usd ELSE 0 END
                        FROM public.llm_budget WHERE workspace_id IS NULL AND purse = 'INSTALLATION'
                        """;
                BigDecimal before = Objects.requireNonNull(application.queryForObject(balance, BigDecimal.class));
                UUID call = UUID.randomUUID();
                application.update("""
                        INSERT INTO public.llm_usage_event (id, job_type, source_type, source_id, model_kind, pricing_state,
                            initial_pricing_state, cost_usd, started_at, occurred_at)
                        VALUES (?, 'PROBE', 'PROBE', ?, 'CHAT', 'PRICED', 'PRICED', 0.25, now(), now())
                        """, call, call);
                assertThat(application.queryForObject(balance, BigDecimal.class))
                        .isEqualByComparingTo(before.add(new BigDecimal("0.25")));

                application.update("UPDATE public.llm_usage_event SET cost_usd = 0.75 WHERE id = ?", call);
                assertThat(application.queryForObject(balance, BigDecimal.class))
                        .isEqualByComparingTo(before.add(new BigDecimal("0.75")));
            } finally {
                connection.rollback();
            }
        }
    }

    /** A database that the administrator migrated, as every installation before 1.0 did. */
    @Test
    void shouldMoveEveryObjectToTheOwnerWhenTheAdministratorMigratedTheDatabase() throws SQLException {
        TestDatabase database = PostgreSQLTestContainer.createMigratedDatabase("hephaestus_roles_moved");

        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_moved");

        try (Connection connection = connect(database)) {
            // CREATE DATABASE ... TEMPLATE restores the schema and history with the target database's default ACL.
            assertNoTemporaryGrants(jdbc(connection));
            List<@Nullable String> elsewhere =
                    jdbc(connection).queryForList("""
                            SELECT c.oid::regclass::text FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                            WHERE (n.nspname = 'partman' OR n.oid IN""" + OwnSchemas.OIDS + """
                            ) AND c.relkind IN ('r', 'p', 'v', 'm', 'S', 'f')
                              AND c.relowner <> 'hephaestus_owner'::regrole
                              AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_class'::regclass
                                              AND d.objid = c.oid AND d.deptype = 'e')
                            UNION ALL
                            SELECT p.oid::regprocedure::text FROM pg_proc p
                            JOIN pg_namespace n ON n.oid = p.pronamespace
                            WHERE (n.nspname = 'partman' OR n.oid IN""" + OwnSchemas.OIDS + """
                            ) AND p.proowner <> 'hephaestus_owner'::regrole
                              AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                                              AND d.objid = p.oid AND d.deptype = 'e')
                            """, String.class);
            assertThat(elsewhere).isEmpty();
        }
        // The owner migrates it from now on: Liquibase writes its history and lock tables as the owner.
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        assertApplicationWorks(database);
    }

    /**
     * The migrations own the rights on what exists. Each way to a current database ends with the rights of a fresh
     * install, and a later role setup changes none of them.
     */
    @Test
    void shouldGiveTheSameRightsWhenADatabaseIsInstalledSetUpAgainUpgradedMovedOrRestored() throws Exception {
        String fresh = "hephaestus_roles_rights";
        TestDatabase installed = TestDatabaseCleanup.createDatabase(fresh);
        PostgreSQLTestContainer.applyDatabaseRoles(fresh);
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(installed), "dev,prod");
        List<String> rights = rights(installed);
        assertThat(rights)
                .contains(
                        "hephaestus_app review_person: DELETE INSERT SELECT",
                        "hephaestus_app calibration_capture: DELETE INSERT SELECT",
                        "hephaestus_app calibration_capture.note: UPDATE",
                        "hephaestus_app calibration_file: DELETE INSERT SELECT",
                        "hephaestus_app privacy_journal_backup_horizon: SELECT",
                        "hephaestus_app maintain_auth_event_partitions(): EXECUTE")
                .noneMatch(right -> right.contains("forget_feedback_calls(")
                        || right.contains("clear_feedback_call_content(")
                        || right.contains("feedback_call_export_changed("));

        TestDatabase upgraded = TestDatabaseCleanup.createDatabase("hephaestus_roles_rights_upgraded");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_rights_upgraded");
        PracticeMigrationFixture.upgradeBefore(
                PostgreSQLTestContainer.asOwner(upgraded), "dev,prod", "-fix-application-role-rights.xml");
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(upgraded))) {
            var owner = jdbc(connection);
            // The rights that the role setup of an earlier release gave before each migration.
            owner.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO hephaestus_app");
            for (String routine : owner.queryForList("""
                    SELECT p.oid::regprocedure::text FROM pg_proc p
                    WHERE p.pronamespace = 'public'::regnamespace AND p.proowner = 'hephaestus_owner'::regrole
                    """, String.class)) {
                owner.execute("GRANT EXECUTE ON ROUTINE " + routine + " TO hephaestus_app");
            }
            // The migration that made this table ran before the reporter role existed.
            owner.execute("REVOKE ALL ON privacy_journal_backup_horizon FROM hephaestus_backup_reporter");
        }
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_rights_upgraded");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(upgraded), "dev,prod");
        assertThat(rights(upgraded)).as("after an upgrade").isEqualTo(rights);

        TestDatabase moved = TestDatabaseCleanup.createDatabase("hephaestus_roles_rights_moved");
        PostgreSQLTestContainer.migrateDatabase(moved, "dev,prod");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_rights_moved");
        assertThat(rights(moved))
                .as("after the first setup of a migrated database")
                .isEqualTo(rights);

        TestDatabase restored = TestDatabaseCleanup.createDatabase("hephaestus_roles_rights_restored");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_rights_restored");
        String administrator = PostgreSQLTestContainer.administrator().username();
        var restore = PostgreSQLTestContainer.execShell(
                "pg_dump -U " + administrator + " -Fc -f /tmp/rights.dump " + fresh + " && pg_restore -U "
                        + administrator + " --exit-on-error --single-transaction"
                        + " -d hephaestus_roles_rights_restored /tmp/rights.dump",
                Map.of());
        assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_rights_restored");
        assertThat(rights(restored)).as("after a restore").isEqualTo(rights);

        // A later migration adds one routine for the server, and one that no role calls by name.
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(installed))) {
            jdbc(connection).execute("""
                    CREATE FUNCTION public.role_probe_open() RETURNS int LANGUAGE sql AS 'SELECT 1';
                    REVOKE ALL ON FUNCTION public.role_probe_open() FROM PUBLIC;
                    CREATE FUNCTION public.role_probe_closed() RETURNS int LANGUAGE sql AS 'SELECT 1';
                    REVOKE ALL ON FUNCTION public.role_probe_closed() FROM PUBLIC, hephaestus_app
                    """);
        }
        List<String> later = new ArrayList<>(rights);
        later.add("hephaestus_app role_probe_open(): EXECUTE");
        PostgreSQLTestContainer.applyDatabaseRoles(fresh);
        assertThat(rights(installed)).as("after a second setup").containsExactlyInAnyOrderElementsOf(later);
        PostgreSQLTestContainer.applyDatabaseRoles(fresh);
        assertThat(rights(installed)).as("after a third setup").containsExactlyInAnyOrderElementsOf(later);
    }

    /** What the application role, the backup reporter and every role can do with each object of the schema. */
    private static List<String> rights(TestDatabase database) throws SQLException {
        try (Connection connection = connect(database)) {
            return List.copyOf(jdbc(connection)
                    .query(
                            """
                    WITH grantee(name) AS (VALUES ('hephaestus_app'), ('hephaestus_backup_reporter'), ('public')),
                    relation AS (
                        SELECT c.oid, c.relkind,""" + OwnSchemas.name("c") + """
                        AS relname FROM pg_class c
                        WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                        AND c.relkind IN ('r', 'p', 'v', 'm', 'f', 'S')
                          AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_class'::regclass
                                          AND d.objid = c.oid AND d.deptype = 'e')
                    ),
                    held(grantee, object, privilege) AS (
                        SELECT g.name, r.relname::text, p.name
                        FROM grantee g, relation r, unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE', 'TRUNCATE',
                            'REFERENCES', 'TRIGGER', 'MAINTAIN']) p(name)
                        WHERE r.relkind <> 'S' AND has_table_privilege(g.name, r.oid, p.name)
                        UNION ALL
                        SELECT g.name, r.relname || '.' || a.attname, p.name
                        FROM grantee g, relation r JOIN pg_attribute a ON a.attrelid = r.oid,
                            unnest(ARRAY['SELECT', 'INSERT', 'UPDATE', 'REFERENCES']) p(name)
                        WHERE r.relkind <> 'S' AND a.attnum > 0 AND NOT a.attisdropped
                          AND has_column_privilege(g.name, r.oid, a.attnum, p.name)
                          AND NOT has_table_privilege(g.name, r.oid, p.name)
                        UNION ALL
                        SELECT g.name, r.relname::text, p.name
                        FROM grantee g, relation r, unnest(ARRAY['USAGE', 'SELECT', 'UPDATE']) p(name)
                        WHERE CASE WHEN r.relkind = 'S' THEN has_sequence_privilege(g.name, r.oid, p.name) END
                        UNION ALL
                        SELECT g.name, f.oid::regprocedure::text, 'EXECUTE'
                        FROM grantee g, pg_proc f
                        WHERE f.pronamespace IN""" + OwnSchemas.OIDS + """
                        AND has_function_privilege(g.name, f.oid, 'EXECUTE')
                          AND NOT EXISTS (SELECT FROM pg_depend d WHERE d.classid = 'pg_proc'::regclass
                                          AND d.objid = f.oid AND d.deptype = 'e')
                    )
                    SELECT grantee || ' ' || object || ': ' || string_agg(privilege, ' ' ORDER BY privilege)
                    FROM held GROUP BY grantee, object ORDER BY 1
                    """,
                            (row, _) -> Objects.requireNonNull(row.getString(1))));
        }
    }

    /** The bundled image preloads pg_stat_statements, which records each utility statement for pg_monitor. */
    @Test
    void shouldKeepThePasswordsOutOfTheStatementStatisticsWhenTheRolesAndTheMonitorAreSetUp() throws SQLException {
        String canary = "canary-" + UUID.randomUUID();
        String monitorPassword = "monitor-" + UUID.randomUUID();
        try (Connection connection = connect(INSTALLED)) {
            var asAdministrator = jdbc(connection);
            recordStatements(asAdministrator);
            asAdministrator.execute("""
                    DO $$ BEGIN
                        IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'roles_monitor') THEN
                            CREATE ROLE roles_monitor LOGIN IN ROLE pg_monitor;
                        END IF;
                    END $$""");
            asAdministrator.execute("GRANT USAGE ON SCHEMA monitoring TO roles_monitor");
            // Without the settings of database-quiet.sql, the statistics keep a password in plain text.
            asAdministrator.execute("ALTER ROLE roles_monitor PASSWORD '" + canary + "'");
        }

        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_installed");
        var monitor = PostgreSQLTestContainer.runChartScriptAs(
                "database-monitor.sh",
                "hephaestus_roles_installed",
                PostgreSQLTestContainer.administrator().username(),
                Map.of("DATABASE_MONITOR_PASSWORD", monitorPassword));
        assertThat(monitor.getExitCode()).as(monitor.getStderr()).isZero();

        TestDatabase asMonitorRole = new TestDatabase(INSTALLED.jdbcUrl(), "roles_monitor", canary);
        try (Connection connection = connect(asMonitorRole)) {
            var asMonitor = jdbc(connection);
            assertThat(recorded(asMonitor, canary)).isPositive();
            for (String password : List.of(
                    PostgreSQLTestContainer.asOwner(INSTALLED).password(),
                    PostgreSQLTestContainer.asApplication(INSTALLED).password(),
                    monitorPassword)) {
                assertThat(recorded(asMonitor, password)).isZero();
                assertThat(PostgreSQLTestContainer.getLogs()).doesNotContain(password);
            }
        }
        // The exporter logs in with the password that the file set.
        try (Connection connection =
                connect(new TestDatabase(INSTALLED.jdbcUrl(), "hephaestus_monitor", monitorPassword))) {
            assertThat(jdbc(connection).queryForObject("SELECT pg_has_role('pg_monitor', 'USAGE')", Boolean.class))
                    .isTrue();
        }
    }

    /**
     * The root of the fix: psql sends only SCRAM verifiers. With every setting that records a statement turned on and
     * without the quiet settings, no plaintext password reaches the log, the statement statistics or a command line.
     */
    @Test
    void shouldSendNoPlaintextPasswordWhenEveryRecordIsOnAndTheQuietSettingsAreSkipped() throws SQLException {
        String commandLines = "/tmp/command-lines-" + UUID.randomUUID();
        String canary = "canary-" + UUID.randomUUID();
        Map<String, String> passwords = rolePasswords();
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            recordStatements(asSuperuser);
            recordEverything(asSuperuser, true);
            try {
                // Skips database-quiet.sql: its marker comes from the command line instead.
                String chart = PostgreSQLTestContainer.chartSqlScript(
                        "hephaestus_roles_installed",
                        PostgreSQLTestContainer.administrator().username(),
                        passwords.keySet(),
                        List.of("database-roles.sql"),
                        List.of("-v", "hephaestus_quiet=true"));
                var environment = new HashMap<>(passwords);
                environment.put("COMMAND_LINE_CANARY", canary);
                // PostgreSQL is the container's first process and adopts each orphan, and it restarts when one
                // ends by a signal: the sampler stops by a flag, and the shell waits for it.
                var result = PostgreSQLTestContainer.execShell(
                        "( while [ ! -e " + commandLines + ".stop ]; do cat /proc/[0-9]*/cmdline 2>/dev/null"
                                + " | tr '\\000' ' '; echo; done ) > " + commandLines + " &\n"
                                + "sampler=$!\ntrap 'touch " + commandLines + ".stop; wait $sampler' EXIT\n"
                                // A control: a command line that does hold a secret, which the sampler must see.
                                + "sh -c 'sleep 0.5' \"$COMMAND_LINE_CANARY\"\n"
                                + chart,
                        environment);
                assertThat(result.getExitCode()).as(result.getStderr()).isZero();
            } finally {
                recordEverything(asSuperuser, false);
            }
            String sampled = PostgreSQLTestContainer.execShell("cat " + commandLines, Map.of())
                    .getStdout();
            assertThat(sampled).as("the sampler saw the control").contains(canary);
            String logs = PostgreSQLTestContainer.getLogs();
            // The log and the statistics hold the statements, with the verifiers that the run set.
            for (String role : List.of("hephaestus_owner", "hephaestus_app")) {
                String verifier = verifierOf(asSuperuser, role);
                assertThat(verifier).startsWith("SCRAM-SHA-256$4096:");
                assertThat(logs).contains(verifier);
            }
            for (String password : passwords.values()) {
                assertThat(logs).doesNotContain(password);
                assertThat(recorded(asSuperuser, password)).isZero();
                assertThat(sampled).doesNotContain(password);
            }
        }
    }

    /** Defense in depth: with the quiet settings, not even a verifier reaches a record. */
    @Test
    void shouldRecordNoVerifierWhenEveryRecordIsOnAndTheQuietSettingsRun() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            recordStatements(asSuperuser);
            recordEverything(asSuperuser, true);
            try {
                PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_installed");
            } finally {
                recordEverything(asSuperuser, false);
            }
            String logs = PostgreSQLTestContainer.getLogs();
            for (String role : List.of("hephaestus_owner", "hephaestus_app")) {
                String verifier = verifierOf(asSuperuser, role);
                assertThat(logs).doesNotContain(verifier);
                assertThat(recorded(asSuperuser, verifier)).isZero();
            }
            for (String password : rolePasswords().values()) {
                assertThat(logs).doesNotContain(password);
                assertThat(recorded(asSuperuser, password)).isZero();
            }
        }
    }

    @Test
    void shouldLetEachRoleSignInWithItsPasswordOverScramWhenOnlyItsVerifierWasSent() throws SQLException {
        String monitorPassword = "monitor-" + UUID.randomUUID();
        String before;
        try (Connection connection = connect(INSTALLED)) {
            before = verifierOf(jdbc(connection), "hephaestus_owner");
        }
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_installed");
        var monitor = PostgreSQLTestContainer.runChartScriptAs(
                "database-monitor.sh",
                "hephaestus_roles_installed",
                PostgreSQLTestContainer.administrator().username(),
                Map.of("DATABASE_MONITOR_PASSWORD", monitorPassword));
        assertThat(monitor.getExitCode()).as(monitor.getStderr()).isZero();

        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            // Each run draws a new salt, as PostgreSQL itself does.
            assertThat(verifierOf(asSuperuser, "hephaestus_owner")).isNotEqualTo(before);
            for (String role : List.of("hephaestus_owner", "hephaestus_app", "hephaestus_monitor")) {
                assertThat(verifierOf(asSuperuser, role)).startsWith("SCRAM-SHA-256$4096:");
            }
        }
        for (TestDatabase login : List.of(
                PostgreSQLTestContainer.asOwner(INSTALLED),
                PostgreSQLTestContainer.asApplication(INSTALLED),
                new TestDatabase(INSTALLED.jdbcUrl(), "hephaestus_monitor", monitorPassword))) {
            try (Connection connection = connect(login)) {
                assertThat(jdbc(connection).queryForObject("SELECT current_user", String.class))
                        .isEqualTo(login.username());
            }
            assertThatThrownBy(() -> connect(new TestDatabase(login.jdbcUrl(), login.username(), "wrong")))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            refused -> assertThat(refused.getSQLState()).isEqualTo("28P01"));
        }
    }

    /** The scripts hand psql the verifiers alone: the process that talks to PostgreSQL never holds a password. */
    @Test
    void shouldGivePsqlNoPasswordWhenAChartScriptRuns() {
        String shimDirectory = "/tmp/no-password-psql-" + UUID.randomUUID();
        // A psql that prints the environment it got instead of connecting.
        String shim = "mkdir -p " + shimDirectory + " && printf '#!/bin/sh\\nenv\\n' > " + shimDirectory
                + "/psql && chmod +x " + shimDirectory + "/psql && PATH=" + shimDirectory + ":$PATH ";
        Map<String, String> monitor = Map.of("DATABASE_MONITOR_PASSWORD", "monitor-" + UUID.randomUUID());
        for (var run :
                List.of(Map.entry("database-roles.sh", rolePasswords()), Map.entry("database-monitor.sh", monitor))) {
            var result =
                    PostgreSQLTestContainer.execShell(shim + "sh /tmp/chart-files/" + run.getKey(), run.getValue());
            assertThat(result.getExitCode()).as(result.getStderr()).isZero();
            for (var password : run.getValue().entrySet()) {
                assertThat(result.getStdout())
                        .contains(password.getKey().replace("_PASSWORD", "_VERIFIER") + "=SCRAM-SHA-256$4096:")
                        .doesNotContain(password.getKey() + "=")
                        .doesNotContain(password.getValue());
            }
        }
    }

    private static Map<String, String> rolePasswords() {
        return Map.of(
                "DATABASE_OWNER_PASSWORD",
                        PostgreSQLTestContainer.asOwner(INSTALLED).password(),
                "DATABASE_APP_PASSWORD",
                        PostgreSQLTestContainer.asApplication(INSTALLED).password());
    }

    /** Every setting that writes a statement to the log or the statistics, for each new session of the superuser. */
    private static void recordEverything(JdbcTemplate asSuperuser, boolean on) {
        String role = PostgreSQLTestContainer.administrator().username();
        Map<String, String> settings = Map.of(
                "log_statement", "all",
                "log_min_duration_statement", "0",
                "log_transaction_sample_rate", "1",
                "debug_print_parse", "on",
                "debug_print_rewritten", "on",
                "pg_stat_statements.track_utility", "on");
        for (var setting : settings.entrySet()) {
            asSuperuser.execute(
                    on
                            ? "ALTER ROLE " + role + " SET " + setting.getKey() + " = '" + setting.getValue() + "'"
                            : "ALTER ROLE " + role + " RESET " + setting.getKey());
        }
    }

    private static String verifierOf(JdbcTemplate asSuperuser, String role) {
        return Objects.requireNonNull(
                asSuperuser.queryForObject("SELECT rolpassword FROM pg_authid WHERE rolname = ?", String.class, role));
    }

    /** A managed PostgreSQL service gives an administrator with CREATEROLE and CREATEDB, no superuser. */
    @Test
    void shouldSetUpTheRolesWhenTheAdministratorIsNoSuperuser() throws SQLException {
        String administrator = "roles_managed_admin";
        String monitorPassword = "monitor-" + UUID.randomUUID();
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            recordStatements(asSuperuser);
            asSuperuser.execute("""
                    DO $$ BEGIN
                        IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'roles_managed_admin') THEN
                            CREATE ROLE roles_managed_admin LOGIN CREATEROLE CREATEDB;
                        END IF;
                    END $$""");
            asSuperuser.execute("ALTER ROLE roles_managed_admin PASSWORD 'managed'");
            // As if it had created both roles: CREATE ROLE gives its creator the ADMIN option alone.
            asSuperuser.execute("GRANT hephaestus_owner, hephaestus_app TO roles_managed_admin"
                    + " WITH ADMIN TRUE, INHERIT FALSE, SET FALSE");
            asSuperuser.execute("REVOKE SET ON PARAMETER pg_stat_statements.track_utility, log_statement"
                    + " FROM roles_managed_admin");
        }
        TestDatabase postgres = new TestDatabase(
                INSTALLED.jdbcUrl().replace("hephaestus_roles_installed", "postgres"), administrator, "managed");
        try (Connection connection = connect(postgres)) {
            jdbc(connection).execute("CREATE DATABASE hephaestus_roles_managed");
        }

        // The monitor's file does not run without the quiet settings, and the quiet settings stop this
        // administrator, which may not turn off the statement statistics: no password reaches them.
        Map<String, String> monitorEnvironment = Map.of("DATABASE_MONITOR_PASSWORD", monitorPassword);
        var alone = PostgreSQLTestContainer.runChartSqlAs(
                "hephaestus_roles_managed", administrator, monitorEnvironment, List.of("database-monitor.sql"));
        assertThat(alone.getExitCode()).isNotZero();
        assertThat(alone.getStderr()).contains("run database-quiet.sql first");
        var quietMonitor = PostgreSQLTestContainer.runChartScriptAs(
                "database-monitor.sh", "hephaestus_roles_managed", administrator, monitorEnvironment);
        assertThat(quietMonitor.getExitCode()).isNotZero();
        assertThat(quietMonitor.getStderr()).contains("pg_stat_statements.track_utility is on");
        try (Connection connection = connect(INSTALLED)) {
            assertThat(recorded(jdbc(connection), monitorPassword)).isZero();
        }

        var refused = PostgreSQLTestContainer.runDatabaseRolesAs("hephaestus_roles_managed", administrator);
        assertThat(refused.getExitCode()).isNotZero();
        assertThat(refused.getStderr()).contains("pg_stat_statements.track_utility is on");

        try (Connection connection = connect(INSTALLED)) {
            jdbc(connection)
                    .execute("GRANT SET ON PARAMETER pg_stat_statements.track_utility, log_statement"
                            + " TO roles_managed_admin");
        }
        // A log of every statement, which it may not turn off, stops it too.
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("ALTER ROLE roles_managed_admin SET log_min_duration_statement = 0");
            try {
                var logged = PostgreSQLTestContainer.runDatabaseRolesAs("hephaestus_roles_managed", administrator);
                assertThat(logged.getExitCode()).isNotZero();
                assertThat(logged.getStderr()).contains("log_min_duration_statement is 0");
            } finally {
                asSuperuser.execute("ALTER ROLE roles_managed_admin RESET log_min_duration_statement");
            }
        }

        var result = PostgreSQLTestContainer.runDatabaseRolesAs("hephaestus_roles_managed", administrator);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();

        TestDatabase database = new TestDatabase(
                INSTALLED.jdbcUrl().replace("hephaestus_roles_installed", "hephaestus_roles_managed"),
                administrator,
                "managed");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        // A run on the migrated schema grants nothing that this administrator may not grant.
        var again = PostgreSQLTestContainer.runDatabaseRolesAs("hephaestus_roles_managed", administrator);
        assertThat(again.getExitCode()).as(again.getStderr()).isZero();
        assertThat(again.getStderr()).doesNotContain("no privileges were granted");
        try (Connection connection = connect(database)) {
            assertThat(jdbc(connection)
                            .queryForObject(
                                    "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()",
                                    String.class))
                    .isEqualTo(PostgreSQLTestContainer.OWNER_USER);
        }
        assertApplicationWorks(database);
    }

    /** The statement statistics of the whole server, readable in the installed database. */
    private static void recordStatements(JdbcTemplate asSuperuser) {
        asSuperuser.execute("CREATE SCHEMA IF NOT EXISTS monitoring");
        asSuperuser.execute("CREATE EXTENSION IF NOT EXISTS pg_stat_statements SCHEMA monitoring");
    }

    private static long recorded(JdbcTemplate jdbc, String text) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM monitoring.pg_stat_statements WHERE strpos(query, ?) > 0", Long.class, text);
        return count == null ? 0 : count;
    }

    @Test
    void shouldStopWhenARoleHasAnAttributeThatEscapesAGrant() throws SQLException {
        try (Connection connection = connect(INSTALLED)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("ALTER ROLE hephaestus_app BYPASSRLS");
            try {
                assertThatThrownBy(() -> PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_installed"))
                        .hasMessageContaining("must not be superusers, bypass row-level security");
            } finally {
                asSuperuser.execute("ALTER ROLE hephaestus_app NOBYPASSRLS");
            }
        }
    }

    /** A database created before PostgreSQL 15 keeps public owned by the bootstrap superuser, and PUBLIC's CREATE. */
    @Test
    void shouldTakeCreateInPublicFromEveryRoleButTheOwnerWhenTheDatabaseIsOlderThanPostgresql15() throws SQLException {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_roles_upgraded");
        try (Connection connection = connect(database)) {
            var asSuperuser = jdbc(connection);
            asSuperuser.execute("ALTER SCHEMA public OWNER TO " + database.username());
            asSuperuser.execute("GRANT CREATE ON SCHEMA public TO PUBLIC");
        }

        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_upgraded");

        try (Connection connection = connect(database)) {
            assertThat(jdbc(connection).queryForList("""
                                    SELECT has_schema_privilege('hephaestus_app', 'public', 'CREATE') AS app,
                                           has_schema_privilege('hephaestus_owner', 'public', 'CREATE') AS owner""").getFirst().values()).containsExactly(false, true);
        }
        // The owner migrates into public, and the application role still cannot create there.
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            assertThatThrownBy(() -> jdbc(connection).execute("CREATE TABLE public.role_probe (id bigint)"))
                    .rootCause()
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            refused -> assertThat(refused.getSQLState()).isEqualTo("42501"));
        }
    }

    /** The migrations never update an extension, and the administrator may own one, as before 1.0. */
    @Test
    void shouldUpdateAnExtensionToTheVersionOfTheImageWhenTheRolesAreSetUp() throws SQLException {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_roles_extension");
        try (Connection connection = connect(database)) {
            jdbc(connection).execute("CREATE EXTENSION citext VERSION '1.6'");
        }

        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_roles_extension");

        try (Connection connection = connect(database)) {
            assertThat(jdbc(connection).queryForObject("""
                                    SELECT e.extversion = a.default_version
                                    FROM pg_extension e JOIN pg_available_extensions a ON a.name = e.extname
                                    WHERE e.extname = 'citext'""", Boolean.class)).isTrue();
        }
    }

    private static void assertApplicationWorks(TestDatabase database) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var asApplication = jdbc(connection);
            assertThat(asApplication.queryForObject("SELECT current_user", String.class))
                    .isEqualTo(PostgreSQLTestContainer.APP_USER);
            // The roles wait for the schema by reading the migration history.
            assertThat(asApplication.queryForObject("SELECT count(*) FROM databasechangelog", Long.class))
                    .isPositive();
            asApplication.execute("SELECT maintain_auth_event_partitions()");
            Long id = asApplication.queryForObject(
                    "INSERT INTO auth_event (id, event_type, result) VALUES (nextval('auth_event_id_seq'), 'LOGIN',"
                            + " 'SUCCESS') RETURNING id",
                    Long.class);
            assertThat(asApplication.queryForObject("SELECT count(*) FROM auth_event WHERE id = ?", Long.class, id))
                    .isEqualTo(1L);
            // The privacy journal reads each ID sequence that a fact can name, and erasure recovery moves it.
            assertThat(asApplication.queryForObject("""
                            SELECT count(*) > 0 AND bool_and(has_sequence_privilege(c.oid, 'SELECT')
                                AND has_sequence_privilege(c.oid, 'UPDATE'))
                            FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                            WHERE c.relkind = 'S' AND n.oid IN""" + OwnSchemas.OIDS + """
                            """, Boolean.class))
                    .isTrue();
        }
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
