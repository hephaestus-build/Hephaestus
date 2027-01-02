package de.tum.cit.aet.hephaestus.platform.persistence;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PermissionDeniedDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationPolicyDatabaseTest {
    private static final Map<String, String> INSTANCE_TABLES = Map.ofEntries(
            entry("databasechangelog", "Liquibase records which changes ran on the database."),
            entry("databasechangeloglock", "Liquibase serializes changes to the database."),
            entry("organization", "Host lookup precedes the selection of an organization."),
            entry("auth_rate_limit_bucket", "The installation limits requests before authentication."),
            entry("learning_catalog_entry", "The installation offers one catalog to every organization."),
            entry("connection_public_address", "The installation publishes one callback address."),
            entry("database_restore", "A restore applies to the whole database."),
            entry("event_publication", "the handler binds the organization before it reads"),
            entry(
                    "organization_erasure",
                    "The receipt outlives its organization. The application has no grant on it, only on the erasure function."),
            entry("fx_rate", "Model costs use the same exchange rates across the installation."),
            entry("github.webhook_redelivery_position", "The redelivery job keeps the app cursor."),
            entry("instance_llm_settings", "The operator sets the model defaults."),
            entry("jwt_signing_key", "The server signs tokens for all hosts."),
            entry("llm_call_pool", "The installation shares capacity between model calls."),
            entry("llm_connection", "The operator registers model providers for the installation."),
            entry("llm_model", "The operator registers the available models."),
            entry("llm_model_price", "A price belongs to a model."),
            entry("privacy_journal_backup_horizon", "The backup horizon covers all organizations."),
            entry("privacy_journal_prune_floor", "The journal has one retention floor."),
            entry("provenance_signing_key", "The installation signs its exports."),
            entry("provider_resource_operation", "The installation tracks remote resources after a connection ends."),
            entry("public_usage_policy", "The installation has one switch for its Statistics page."),
            entry("restore_barrier", "A restore holds the entire installation."),
            entry("shedlock", "Scheduled jobs coordinate across server replicas."),
            entry("system_secret", "The server protects its own keys."));

    @Test
    void eachApplicationTableHasReadAndWritePoliciesOrAnInstanceReason() {
        var owner =
                PostgreSQLTestContainer.ownerJdbc(TestDatabaseCleanup.createMigratedDatabase("organization_tables"));
        assertThat(unequalPolicies(owner)).isEmpty();
        assertThat(onlyRestricted(owner)).isEmpty();
        assertThat(unprotected(owner)).containsExactlyInAnyOrderElementsOf(INSTANCE_TABLES.keySet());
        assertThat(INSTANCE_TABLES.values()).allMatch(reason -> !reason.isBlank());

        owner.execute("""
                CREATE SCHEMA extra_tool;
                CREATE TABLE extra_tool.unknown (value bigint);
                CREATE TABLE forgotten (workspace_id bigint NOT NULL);
                ALTER TABLE forgotten ENABLE ROW LEVEL SECURITY;
                CREATE POLICY too_wide ON forgotten TO hephaestus_app USING (workspace_id=1) WITH CHECK (true);
                CREATE POLICY implicit_check ON forgotten TO hephaestus_app USING (true);
                CREATE TABLE renamed_owner (tenant bigint REFERENCES organization(id));
                DROP POLICY organization_scope ON github.repository;
                DROP POLICY organization_scope ON account_export;
                CREATE POLICY bypass ON account TO hephaestus_app USING (true);
                """);
        assertThat(unequalPolicies(owner)).contains("too_wide", "implicit_check");
        assertThat(unprotected(owner))
                .contains(
                        "extra_tool.unknown",
                        "forgotten",
                        "renamed_owner",
                        "github.repository",
                        "account_export",
                        "account");
    }

    @Test
    void anOrganizationReadsAndChangesOnlyItsOwnFirstAdministrator() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_first_admin");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES
                    (1, 'one.example.test', 'One'), (2, 'two.example.test', 'Two'), (3, 'three.example.test', 'Three');
                INSERT INTO integration_server (id, organization_id, type, server_url) VALUES
                    (31, 1, 'GITHUB', 'https://github.com'), (32, 2, 'GITHUB', 'https://github.com'),
                    (33, 3, 'GITHUB', 'https://github.com');
                INSERT INTO first_admin (organization_id, server_id, subject) VALUES (1, 31, '101'), (2, 32, '102');
                """);
        var subjects = "SELECT subject FROM first_admin ORDER BY organization_id";
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForList(subjects, String.class))
                    .as("no organization")
                    .isEmpty();
            jdbc.execute("SET hephaestus.organization_id = '1'");
            assertThat(jdbc.queryForList(subjects, String.class)).containsExactly("101");
            // The statements name no organization, so only the policy protects the other row.
            assertThat(jdbc.update("UPDATE first_admin SET subject = '201'")).isOne();
            assertThat(jdbc.update("UPDATE first_admin SET subject = '999' WHERE organization_id = 2"))
                    .isZero();
            assertThatThrownBy(() -> jdbc.update(
                            "INSERT INTO first_admin (organization_id, server_id, subject) VALUES (3, 33, '999')"))
                    .isInstanceOf(PermissionDeniedDataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE first_admin SET organization_id = 3, server_id = 33"))
                    .isInstanceOf(PermissionDeniedDataAccessException.class);
            assertThat(owner.queryForList(subjects, String.class)).containsExactly("201", "102");
            assertThat(jdbc.update("DELETE FROM first_admin")).isOne();
        }
        assertThat(owner.queryForList(subjects, String.class)).containsExactly("102");
    }

    @Test
    void eachWorkspaceCanUseAnInstallationOncePerApp() {
        var database = TestDatabaseCleanup.createMigratedDatabase("installation_events");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES
                    (9, 'example.test', 'Example'), (10, 'another.test', 'Example');
                INSERT INTO workspace (id, organization_id, display_name, slug, status, created_at) VALUES
                    (90, 9, 'Example', 'example', 'ACTIVE', now()),
                    (91, 9, 'Second', 'second', 'ACTIVE', now()),
                    (92, 10, 'Example', 'example', 'ACTIVE', now());
                INSERT INTO integration_server (id, organization_id, type, server_url) VALUES
                    (101, 9, 'GITHUB', 'https://github.com'), (102, 10, 'GITHUB', 'https://github.com');
                INSERT INTO github.organization (id, server_id, native_id, login) VALUES
                    (111, 101, 123, 'example'), (112, 102, 123, 'example');
                """);
        var insert = """
                INSERT INTO connection (id, workspace_id, kind, credentials_associated_data, state, config,
                                        origin, server_url, server_id, github_app_id, github_installation_id,
                                        root_native_id, root_type, root_path)
                    VALUES (?, ?, 'GITHUB', 'fixture', 'ACTIVE', '{"mode":"GITHUB_APP"}',
                            'https://github.com', 'https://github.com', ?, ?, 92, 123, 'ORG', 'example')
                """;
        owner.update(insert, 1, 90, 101, 8);
        owner.update(insert, 2, 91, 101, 8);
        owner.update(insert, 3, 92, 102, 8);
        owner.update(insert, 4, 90, 101, 7);
        assertThatThrownBy(() -> owner.update(insert, 5, 90, 101, 8)).isInstanceOf(DuplicateKeyException.class);
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            var workspace = "SELECT public.runtime_workspace_organization(90)";
            assertThat(jdbc.queryForObject(workspace, Long.class)).isNull();
            jdbc.execute("SET hephaestus.runtime_callback = 'on'");
            assertThat(jdbc.queryForObject(workspace, Long.class)).isEqualTo(9L);
            jdbc.execute("RESET hephaestus.runtime_callback");
            jdbc.execute("SET hephaestus.organization_id = '9'");
            var active =
                    "SELECT id FROM connection WHERE github_app_id=8 AND github_installation_id=92 AND state='ACTIVE' ORDER BY id";
            jdbc.execute("SET hephaestus.owner_workspace = '91'");
            assertThat(jdbc.queryForList(active, Long.class)).containsExactly(2L);
            jdbc.execute("SET hephaestus.owner_workspace = '90'");
            assertThat(jdbc.queryForList(active, Long.class)).containsExactly(1L);
            var link =
                    "INSERT INTO github.workspace_organization(workspace_id, connection_id, organization_id) VALUES(90, 1, ?)";
            assertThatThrownBy(() -> jdbc.update(link, 112)).isInstanceOf(PermissionDeniedDataAccessException.class);
            assertThat(jdbc.update(link, 111)).isOne();
            assertThat(jdbc.update("UPDATE connection SET state='DISCONNECTED' WHERE id IN (1,2,3)"))
                    .isOne();
            assertThat(jdbc.queryForList(active, Long.class)).isEmpty();
            jdbc.execute("SET hephaestus.organization_id = '10'; SET hephaestus.owner_workspace = '92'");
            assertThat(jdbc.queryForList(active, Long.class)).containsExactly(3L);
        }
        owner.update(insert, 5, 90, 101, 8);
    }

    @Test
    void sessionAddressesMatchTheWriters() {
        var database = TestDatabaseCleanup.createMigratedDatabase("session_addresses");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES (9, 'example.test', 'Example');
                INSERT INTO workspace (id, organization_id, display_name, slug, status, created_at)
                    VALUES (90, 9, 'Example', 'example', 'ACTIVE', now());
                INSERT INTO account (organization_id, id, display_name) VALUES (9, 41, 'Sam');
                """);
        var insert = "INSERT INTO session(address,workspace_id,account_id) VALUES (?,90,?)";
        owner.update(insert, Sessions.shared(123), null);
        owner.update(insert, Sessions.place("90/3/T1/C1"), null);
        owner.update(insert, Sessions.personal(90, 41), 41);
        for (String invalid : List.of(
                "work:123",
                "shared:0",
                "shared:01",
                "shared:-1",
                "shared:1a",
                "shared:10000000000000000000",
                Sessions.place("91/3/T1/C1"),
                Sessions.place("90/"),
                Sessions.place("90/3/T1/C 1"),
                Sessions.personal(90, 42))) {
            assertThatThrownBy(() -> owner.update(insert, invalid, null))
                    .as(invalid)
                    .hasMessageContaining("ck_session_address");
        }
        assertThatThrownBy(() -> owner.update(insert, Sessions.personal(91, 41), 41))
                .hasMessageContaining("ck_session_address");
    }

    /**
     * Rows of two workspaces of one organization in every table with an owner policy. Only the policies and the grants
     * are the real ones: the keys, the checks and the triggers go, so that a row needs no parent.
     */
    @Test
    void eachOwnedTableOpensOnlyWithItsOwnerBound() {
        var database = TestDatabaseCleanup.createMigratedDatabase("owned_rows");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, host, name) VALUES (1, 'one.example.test', 'One');
                INSERT INTO workspace (id, organization_id, display_name, slug, status, created_at) VALUES
                    (90, 1, 'Example', 'example', 'ACTIVE', now()), (91, 1, 'Second', 'second', 'ACTIVE', now());
                INSERT INTO account (organization_id, id, display_name) VALUES (1, 41, 'Sam'), (1, 42, 'Alex');
                INSERT INTO integration_server (id, organization_id, type, server_url) VALUES
                    (1, 1, 'GITHUB', 'https://github.example.test');
                INSERT INTO github.organization (id, native_id, login, server_id) VALUES (1, 11, 'example', 1);
                """);
        owner.execute("""
                CREATE TABLE public.lenient (workspace_id bigint NOT NULL);
                ALTER TABLE public.lenient ENABLE ROW LEVEL SECURITY;
                CREATE POLICY lenient_owner ON public.lenient TO hephaestus_app
                    USING (workspace_id = coalesce(public.current_owner_workspace(), workspace_id));
                CREATE TABLE public.silent (workspace_id bigint NOT NULL);
                ALTER TABLE public.silent ENABLE ROW LEVEL SECURITY;
                CREATE POLICY silent_owner ON public.silent TO hephaestus_app
                    USING (workspace_id = public.current_owner_workspace());
                CREATE TABLE public.shared (workspace_id bigint NOT NULL);
                ALTER TABLE public.shared ENABLE ROW LEVEL SECURITY;
                CREATE POLICY shared_owner ON public.shared TO hephaestus_app
                    USING ((SELECT public.required_workspace()) IS NOT NULL);
                GRANT SELECT, INSERT, UPDATE, DELETE ON public.lenient, public.silent, public.shared TO hephaestus_app;
                """);
        var tables = ownedTables(owner);
        tables.forEach(table -> fill(owner, table));
        var app = PostgreSQLTestContainer.asApplication(database);
        var refused = new TreeMap<String, List<String>>();
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("SET hephaestus.organization_id = '1'");
            for (OwnedTable table : tables) {
                var faults = faults(jdbc, table);
                if (!faults.isEmpty()) refused.put(table.name(), faults);
            }
        }
        assertThat(refused.remove("lenient")).contains("opens with nothing bound", "opens for an account");
        assertThat(refused.remove("silent")).contains("opens with nothing bound", "opens for an account");
        assertThat(refused.remove("shared"))
                .contains(
                        "reads another owner",
                        "changes another owner",
                        "inserts another owner",
                        "deletes another owner");
        assertThat(tables).hasSizeGreaterThan(100);
        // A budget decision of a workspace reads the purse of its organization in the same statement.
        assertThat(refused.remove("llm_budget"))
                .containsExactly(
                        "opens the rows of no owner with nothing bound",
                        "reads the rows of no owner",
                        "deletes another owner");
        assertThat(refused).isEmpty();
    }

    /**
     * An account policy is only a second way in, and the workspace is the owner.
     *
     * @param ownerless a row can have no owner: it opens only for a step that binds "no workspace"
     */
    private record OwnedTable(
            String name,
            String key,
            boolean person,
            boolean ownerless,
            boolean update,
            boolean insert,
            boolean delete) {
        long own() {
            return key.equals("workspace_id") ? 90 : 41;
        }
    }

    private static List<OwnedTable> ownedTables(JdbcTemplate owner) {
        return owner.query(
                """
                SELECT c.oid::regclass::text AS name, o.key, o.person,
                       (SELECT NOT attnotnull FROM pg_attribute WHERE attrelid = c.oid AND attname = o.key) AS ownerless,
                       has_column_privilege('hephaestus_app', c.oid, o.key, 'UPDATE') AS updates,
                       has_column_privilege('hephaestus_app', c.oid, o.key, 'INSERT') AS inserts,
                       has_table_privilege('hephaestus_app', c.oid, 'DELETE') AS deletes
                FROM pg_class c CROSS JOIN LATERAL (
                    SELECT CASE WHEN bool_or(pg_get_expr(p.polqual, c.oid) LIKE '%required_account()%')
                                THEN 'account_id' ELSE 'workspace_id' END AS key,
                           bool_or(pg_get_expr(p.polqual, c.oid) LIKE '%current_owner_account()%') AS person
                    FROM pg_policy p WHERE p.polrelid = c.oid AND p.polpermissive
                        AND p.polname NOT IN ('organization_scope', 'integration_app_owner')) o
                WHERE c.relkind IN ('r', 'p') AND NOT c.relispartition AND c.relrowsecurity
                    AND o.person IS NOT NULL AND c.relnamespace IN""" + OwnSchemas.OIDS,
                (row, number) -> new OwnedTable(
                        Objects.requireNonNull(row.getString("name")),
                        Objects.requireNonNull(row.getString("key")),
                        row.getBoolean("person"),
                        row.getBoolean("ownerless"),
                        row.getBoolean("updates"),
                        row.getBoolean("inserts"),
                        row.getBoolean("deletes")));
    }

    private static void fill(JdbcTemplate owner, OwnedTable table) {
        var statements = owner.queryForList("""
                SELECT format('ALTER TABLE %1$s DROP CONSTRAINT IF EXISTS %2$I CASCADE', conrelid::regclass, conname)
                FROM pg_constraint WHERE conrelid = to_regclass(?1) AND contype IN ('p', 'u', 'x', 'f', 'c')
                UNION ALL
                SELECT format('DROP INDEX IF EXISTS %s', indexrelid::regclass) FROM pg_index
                WHERE indrelid = to_regclass(?1) AND indisunique
                UNION ALL
                SELECT format('ALTER TABLE %s ALTER %I DROP NOT NULL', attrelid::regclass, attname)
                FROM pg_attribute WHERE attrelid = to_regclass(?1) AND attnum > 0 AND attnotnull AND attidentity = ''
                    AND attname NOT IN ('workspace_id', 'account_id')
                UNION ALL
                SELECT format('ALTER TABLE %s DISABLE TRIGGER USER', to_regclass(?1))
                UNION ALL
                SELECT format('INSERT INTO %s (%s) SELECT %s FROM generate_series(0, 1) n', attrelid::regclass,
                              string_agg(attname, ','), string_agg(CASE attname WHEN 'workspace_id' THEN '90 + n'
                                  WHEN 'account_id' THEN '41 + n' ELSE '1' END, ','))
                FROM pg_attribute WHERE attrelid = to_regclass(?1)
                    AND attname IN ('workspace_id', 'account_id', 'organization_id')
                GROUP BY attrelid
                """.replace("?1", "'" + table.name() + "'"), String.class);
        owner.execute(String.join(";", statements));
        if (table.ownerless())
            owner.execute(Objects.requireNonNull(owner.queryForObject("""
                    SELECT format('INSERT INTO %s (%s) VALUES (%s)', attrelid::regclass, string_agg(attname, ','),
                                  string_agg(CASE attname WHEN ? THEN 'NULL' WHEN 'workspace_id' THEN '90'
                                      WHEN 'account_id' THEN '41' ELSE '1' END, ','))
                    FROM pg_attribute WHERE attrelid = to_regclass(?)
                        AND attname IN ('workspace_id', 'account_id', 'organization_id')
                    GROUP BY attrelid
                    """, String.class, table.key(), table.name())));
    }

    private static List<String> faults(JdbcTemplate jdbc, OwnedTable table) {
        var faults = new ArrayList<String>();
        String read = "SELECT " + table.key() + " FROM " + table.name() + " WHERE " + table.key() + " IS NOT NULL";
        bind(jdbc, "", "");
        if (!raises(jdbc, read, "is bound")) faults.add("opens with nothing bound");
        if (table.key().equals("workspace_id") && !table.person()) {
            bind(jdbc, "", "41");
            if (!raises(jdbc, read, "is bound")) faults.add("opens for an account");
        }
        String ownerless = "SELECT 1 FROM " + table.name() + " WHERE " + table.key() + " IS NULL";
        if (table.ownerless()) {
            bind(jdbc, "", "");
            if (!raises(jdbc, ownerless, "is bound")) faults.add("opens the rows of no owner with nothing bound");
            bind(jdbc, "0", "");
            if (jdbc.queryForList(ownerless).isEmpty()) faults.add("hides the rows of no owner");
            if (!jdbc.queryForList(read).isEmpty()) faults.add("reads an owner from no workspace");
        }
        if (table.key().equals("workspace_id")) bind(jdbc, "90", "");
        else bind(jdbc, "", "41");
        long other = table.own() + 1;
        if (!jdbc.queryForList(read, Long.class).equals(List.of(table.own()))) faults.add("reads another owner");
        if (table.ownerless() && !jdbc.queryForList(ownerless).isEmpty()) faults.add("reads the rows of no owner");
        if (table.update() && !refuses(jdbc, "UPDATE " + table.name() + " SET " + table.key() + " = " + other))
            faults.add("changes another owner");
        if (table.insert()
                && !refuses(jdbc, "INSERT INTO " + table.name() + " (" + table.key() + ") VALUES (" + other + ")"))
            faults.add("inserts another owner");
        // The people of a review erase themselves, and a workspace deletes none of them.
        if (table.delete() && jdbc.update("DELETE FROM " + table.name()) > 1) faults.add("deletes another owner");
        return faults;
    }

    private static void bind(JdbcTemplate jdbc, String workspace, String account) {
        jdbc.execute("SET hephaestus.owner_workspace = '" + workspace + "'; SET hephaestus.owner_account = '" + account
                + "'");
    }

    /** A second policy of the table can ask for the owner that is not bound, before PostgreSQL compares the row. */
    private static boolean refuses(JdbcTemplate jdbc, String statement) {
        return raises(jdbc, statement, "row-level security|is bound");
    }

    private static boolean raises(JdbcTemplate jdbc, String statement, String reason) {
        try {
            jdbc.execute(statement);
            return false;
        } catch (DataAccessException refused) {
            assertThat(refused).as(statement).rootCause().message().containsPattern(reason);
            return true;
        }
    }

    /**
     * The tables that only the organization protects, with one row of each of two organizations. Every key of a row has
     * the number of its organization, so a policy that reads a parent row finds the parent.
     */
    @Test
    void eachTableWithOnlyAnOrganizationPolicyOpensOnlyForItsOrganization() {
        var database = TestDatabaseCleanup.createMigratedDatabase("organization_rows");
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        for (String preparation : ONE_ROW_FOR_EACH_ORGANIZATION)
            owner.queryForList(preparation, String.class).forEach(owner::execute);
        var tables = owner.queryForList("""
                SELECT p.polrelid::regclass::text AS name,
                       (SELECT string_agg(DISTINCT format('%I = %L', a.attname, CASE a.atttypid WHEN 'uuid'::regtype
                            THEN '00000000-0000-0000-0000-000000000002' ELSE '2' END), ', ')
                        FROM pg_depend d JOIN pg_attribute a ON a.attrelid = p.polrelid AND a.attnum = d.refobjsubid
                        WHERE d.classid = 'pg_policy'::regclass AND d.objid = p.oid AND d.refobjid = p.polrelid
                            AND has_column_privilege('hephaestus_app', p.polrelid, a.attnum, 'UPDATE')) AS keys
                FROM pg_policy p WHERE p.polname = 'organization_scope' AND p.polpermissive
                """);
        assertThat(tables).hasSizeGreaterThan(50);
        assertThat(organizationFaults(database, tables)).isEmpty();

        owner.execute("""
                ALTER POLICY organization_scope ON github.review_thread USING (true);
                ALTER POLICY organization_scope ON account WITH CHECK (true);
                """);
        assertThat(organizationFaults(database, tables))
                .contains("github.review_thread reads another organization", "account changes the organization");
    }

    private static final List<String> ONE_ROW_FOR_EACH_ORGANIZATION = List.of("""
            SELECT format('INSERT INTO organization (id, host, name) VALUES (%1$s, %2$L, %2$L)', n, n || '.example.test')
            FROM generate_series(1, 2) n
            """, """
            SELECT format('ALTER TABLE %s DROP CONSTRAINT IF EXISTS %I CASCADE', conrelid::regclass, conname)
            FROM pg_constraint JOIN pg_policy ON polrelid = conrelid AND polname = 'organization_scope'
            WHERE contype IN ('p', 'u', 'x', 'f', 'c')
            """, """
            SELECT format('DROP INDEX %s', indexrelid::regclass)
            FROM pg_index JOIN pg_policy ON polrelid = indrelid AND polname = 'organization_scope' WHERE indisunique
            """, """
            SELECT format('ALTER TABLE %s DISABLE TRIGGER USER', polrelid::regclass)
            FROM pg_policy WHERE polname = 'organization_scope'
            """, """
            SELECT format('ALTER TABLE %s ALTER %I DROP NOT NULL', attrelid::regclass, attname)
            FROM pg_attribute JOIN pg_policy ON polrelid = attrelid AND polname = 'organization_scope'
            WHERE attnum > 0 AND attnotnull AND attidentity = '' AND NOT attisdropped
            """, """
            SELECT format('INSERT INTO %s (%s) OVERRIDING SYSTEM VALUE SELECT %s FROM generate_series(1, 2) n',
                          attrelid::regclass, string_agg(quote_ident(attname), ','),
                          string_agg(CASE WHEN atttypid = 'uuid'::regtype
                                  THEN '(''00000000-0000-0000-0000-00000000000'' || n)::uuid'
                              WHEN atttypid IN ('bigint'::regtype, 'integer'::regtype) THEN 'n' ELSE 'n::text' END, ','))
            FROM pg_attribute JOIN pg_policy ON polrelid = attrelid AND polname = 'organization_scope'
            WHERE attnum > 0 AND NOT attisdropped AND attgenerated = '' AND (attname = 'id' OR attname LIKE '%\\_id')
            GROUP BY attrelid
            """);

    private static List<String> organizationFaults(
            PostgreSQLTestContainer.TestDatabase database, List<Map<String, @Nullable Object>> tables) {
        var faults = new ArrayList<String>();
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("SET hephaestus.organization_id = '1'");
            bind(jdbc, "1", "1");
            for (var table : tables) {
                var name = table.get("name");
                if (jdbc.queryForList("SELECT 1 FROM " + name).size() != 1)
                    faults.add(name + " reads another organization");
                if (table.get("keys") != null && !refuses(jdbc, "UPDATE " + name + " SET " + table.get("keys")))
                    faults.add(name + " changes the organization");
            }
        }
        return faults;
    }

    @Test
    void eachOwnerPolicyReadsItsBindingOnceForAStatement() {
        var owner = PostgreSQLTestContainer.ownerJdbc(TestDatabaseCleanup.createMigratedDatabase("policy_calls"));
        assertThat(callsForEachRow(owner)).isEmpty();
        owner.execute("""
                CREATE TABLE slow (workspace_id bigint NOT NULL);
                CREATE POLICY slow_owner ON slow TO hephaestus_app
                    USING (workspace_id = (SELECT public.required_workspace()))
                    WITH CHECK (workspace_id = public.required_workspace());
                """);
        assertThat(callsForEachRow(owner)).containsExactly("slow_owner");
    }

    private static List<String> callsForEachRow(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT policyname FROM pg_policies
                WHERE regexp_replace(concat(qual, with_check), '\\( SELECT ([a-z_]+)\\(\\) AS \\1\\)', '', 'g')
                    ~ '(required_workspace|workspace_or_none|workspace_or_person|workspace_or_account|required_account)\\(\\)'
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /** A restrictive policy grants nothing: PostgreSQL refuses each row of a table that has no permissive one. */
    private static List<String> onlyRestricted(JdbcTemplate owner) {
        return owner.queryForList("""
                        SELECT schemaname || '.' || tablename FROM pg_policies
                        GROUP BY schemaname, tablename HAVING bool_and(permissive='RESTRICTIVE')
                        """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static List<String> unequalPolicies(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT policyname FROM pg_policies
                WHERE cmd='ALL' AND qual IS DISTINCT FROM with_check
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static List<String> unprotected(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                  AND c.relkind IN ('r','p')
                  -- The parent policy protects a partition only when direct access is closed.
                  AND (NOT c.relispartition OR has_table_privilege('hephaestus_app', c.oid, 'SELECT,INSERT,UPDATE,DELETE'))
                  AND NOT EXISTS (
                      SELECT FROM pg_policy p WHERE p.polrelid=c.oid AND c.relrowsecurity
                      AND p.polname=CASE WHEN c.oid='integration_app'::regclass THEN 'integration_app_owner'
                                         ELSE 'organization_scope' END
                      AND p.polroles=ARRAY['hephaestus_app'::regrole::oid] AND p.polcmd='*'
                      AND p.polqual IS NOT NULL AND p.polwithcheck IS NOT NULL
                      AND (NOT p.polpermissive OR NOT EXISTS (
                          SELECT FROM pg_policy other WHERE other.polrelid=c.oid AND other.oid<>p.oid
                          AND other.polpermissive)))
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }
}
