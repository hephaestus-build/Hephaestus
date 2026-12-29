package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx.running;
import static de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx.stopping;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("database")
class ActiveConnectionAccessDatabaseTest {
    private static final String CHANGELOG = "-connections-active-access-view.xml";
    private static final String FIXTURE = """
        INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
        SELECT id, 'access-' || id, 'Access', 'access', 'ORG', 'ACTIVE' FROM generate_series(981101, 981103) id;
        INSERT INTO identity_provider(type, server_url) VALUES ('GITHUB', 'https://github.com'),
            ('GITHUB', 'https://other.example.org') ON CONFLICT DO NOTHING;
        INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin,
                               github_installation_id, github_app_id)
        SELECT id, id, 'GITHUB', id::text, 'ACTIVE', '{"mode":"GITHUB_APP"}', url, url, id, 42
        FROM (VALUES (981101, 'https://github.com'), (981102, 'https://missing.example.org')) AS sources(id, url);
        INSERT INTO repository(id, provider_id, native_id, name, name_with_owner, html_url,
            is_private, is_archived, is_disabled, visibility, metadata_observed_at, default_branch)
        SELECT 981110, id, 981120, 'project', 'group/project', 'https://github.com/group/project',
            false, false, false, 'PUBLIC', '2020-01-01', 'main' FROM identity_provider
        WHERE type = 'GITHUB' AND server_url = 'https://github.com';
        """;
    private static final String MONITORS = """
        INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner,
                                          native_id, proof_generation, proof_generation_at)
        SELECT id, id, '[]', 'group/project', 981120, 4, '2020-01-01' FROM generate_series(981101, 981103) id;
        """;
    private static final String DISCONNECT = "UPDATE connection SET state = 'DISCONNECTED' WHERE id = 981101";
    private static final String REFUSED = """
        UPDATE connection SET problems = '{"CREDENTIAL_REFUSED":{"revision":1}}' WHERE id = 981101
        """;
    private static final String SUSPENDED = """
        UPDATE connection SET problems = '{"PROVIDER_SUSPENDED":{"revision":1}}' WHERE id = 981101
        """;
    private static final String PROVIDER = " FROM identity_provider WHERE type = 'GITHUB' AND server_url = ?";
    private static final String URL = "https://github.com";

    private enum Store {
        OBSERVATION("""
            SELECT store_repository_observation(981101, 981101, 0, 0, id, 981120, 981101, 4,
                statement_timestamp(), 'PUBLIC', 'PUBLIC', '{}'::jsonb, ?)::text
            """, "981110", "-1"),
        READERS("""
            SELECT store_repository_readers(981101, 981101, 0, 0, id, 981120, 981101, 4,
                statement_timestamp(), 'LISTED', ARRAY[7]::bigint[], ?)::text
            """, "true", "false");

        final String sql;
        final String accepted;
        final String rejected;

        Store(String sql, String accepted, String rejected) {
            this.sql = sql;
            this.accepted = accepted;
            this.rejected = rejected;
        }

        String run(JdbcTemplate jdbc, String url) {
            return run(jdbc, url, 1);
        }

        String run(JdbcTemplate jdbc, String url, long access) {
            return Objects.requireNonNull(jdbc.queryForObject(sql + PROVIDER, String.class, access, url));
        }
    }

    private static final MeetingTransactions MEETING = new MeetingTransactions();
    private static JdbcTemplate app;
    private static TransactionTemplate transaction;

    @BeforeAll
    static void prepare() {
        var db = PostgreSQLTestContainer.createApplicationDatabase("active_access_locks");
        var source = new DriverManagerDataSource(db.jdbcUrl(), db.username(), db.password());
        var watched = (DataSource) MEETING.postProcessAfterInitialization(source, "dataSource");
        app = new JdbcTemplate(watched);
        transaction = new TransactionTemplate(new JdbcTransactionManager(watched));
        app.execute(FIXTURE);
    }

    @BeforeEach
    void reset() {
        app.execute("""
            DELETE FROM repository_to_monitor WHERE id BETWEEN 981101 AND 981103;
            UPDATE connection SET state = 'ACTIVE', problems = '{}', credentials_generation = 0, lifecycle_generation = 0,
                server_url = 'https://github.com', origin = 'https://github.com' WHERE id = 981101;
            UPDATE connection SET repository_access_generation = 1 WHERE id = 981101;
            INSERT INTO repository_to_monitor(id,workspace_id,connection_id,generated_paths,name_with_owner,
                                              native_id,proof_generation,proof_generation_at)
            SELECT id,id,id,'[]','group/project',981120,4,'2020-01-01' FROM generate_series(981101,981102) id;
            """);
    }

    private static <T> T inTransaction(Supplier<T> operation) {
        return Objects.requireNonNull(transaction.execute(status -> operation.get()));
    }

    @ParameterizedTest
    @EnumSource(Store.class)
    void onlyTheMatchingConnectionWaitsForTheStore(Store store) {
        var result = MEETING.meet(
                stopping(() -> inTransaction(() -> store.run(app, URL)), store.sql.strip()),
                running(() -> inTransaction(() -> {
                    assertThat(app.queryForList("SELECT id FROM connection FOR UPDATE SKIP LOCKED", Long.class))
                            .containsExactly(981102L);
                    // A reader's foreign key can hold KEY SHARE on the provider. SHARE or stronger would block this.
                    assertThat(app.queryForList("SELECT id" + PROVIDER + " FOR NO KEY UPDATE NOWAIT", Long.class, URL))
                            .hasSize(1);
                    return app.update(DISCONNECT);
                })));
        assertThat(result.first()).isEqualTo(store.accepted);
        assertThat(result.second()).isOne();
        assertThat(result.secondWaited()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Store.class)
    void anotherProviderDoesNotLockTheConnection(Store store) {
        var result = MEETING.meet(
                stopping(() -> inTransaction(() -> store.run(app, "https://other.example.org")), store.sql.strip()),
                running(() -> app.update(DISCONNECT)));
        assertThat(result.first()).isEqualTo(store.rejected);
        assertThat(result.secondWaited()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(Store.class)
    void storeChecksTheLockedVersionAfterWaiting(Store store) {
        for (String change : List.of(
                DISCONNECT,
                REFUSED,
                SUSPENDED,
                "UPDATE connection SET credentials_generation = 1 WHERE id = 981101",
                "UPDATE connection SET lifecycle_generation = 1 WHERE id = 981101",
                "UPDATE connection SET server_url = 'https://other.example.org', origin = 'https://other.example.org' WHERE id = 981101",
                "UPDATE connection SET repository_access_generation = 2 WHERE id = 981101")) {
            reset();
            var result = MEETING.meet(
                    stopping(() -> inTransaction(() -> app.update(change)), change),
                    running(() -> store.run(app, URL)));
            assertThat(result.first()).isOne();
            assertThat(result.secondWaited()).as(change).isTrue();
            assertThat(result.second()).as(change).isEqualTo(store.rejected);
            assertThat(app.queryForObject(
                            "SELECT proof_generation FROM repository_to_monitor WHERE id = 981101", Long.class))
                    .as(change)
                    .isEqualTo(4L);
        }
    }

    private static final String FUNCTIONS = """
        FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND proname IN (
            'store_repository_observation', 'store_repository_readers', 'capture_repository_observations',
            'monitors_of_repository', 'scm_credential_is_active') ORDER BY proname
        """;

    @Test
    void migrationKeepsAnswersAndPrivilegesAndRollbackRestoresDefinitions() throws Exception {
        String name = "active_access_upgrade";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        var role = PostgreSQLTestContainer.asApplication(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, FIXTURE + MONITORS);
        var definitions = column(
                owner, "SELECT pg_get_functiondef(oid) || coalesce(obj_description(oid, 'pg_proc'), '') " + FUNCTIONS);
        var grants = column(role, "SELECT proname || ':' || has_function_privilege(oid, 'EXECUTE') " + FUNCTIONS);
        assertThat(definitions).hasSize(5);
        var before = answers(role);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(column(role, "SELECT proname || ':' || has_function_privilege(oid, 'EXECUTE') " + FUNCTIONS))
                    .isEqualTo(grants);
            assertThat(column(role, """
                SELECT relname FROM pg_class WHERE oid = 'public.active_connection_access'::regclass
                    AND 'security_invoker=true' = ANY(reloptions)
                    AND has_table_privilege(oid, 'SELECT') AND has_table_privilege(oid, 'UPDATE')
                """)).containsExactly("active_connection_access");
            assertThat(answers(role)).isEqualTo(before);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(column(
                            owner,
                            "SELECT pg_get_functiondef(oid) || coalesce(obj_description(oid, 'pg_proc'), '') "
                                    + FUNCTIONS))
                    .isEqualTo(definitions);
            assertThat(column(
                            owner,
                            "SELECT relname FROM pg_class WHERE oid = to_regclass('public.active_connection_access')"))
                    .isEmpty();
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(answers(role)).isEqualTo(before);
        }
    }

    private static List<String> answers(TestDatabase role) {
        var source = new DriverManagerDataSource(role.jdbcUrl(), role.username(), role.password());
        var jdbc = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new JdbcTransactionManager(source));
        return Objects.requireNonNull(tx.execute(status -> {
            status.setRollbackOnly();
            String capture = Objects.requireNonNull(jdbc.queryForObject("""
                SELECT concat_ws('/', connection_id, credentials_generation, lifecycle_generation, access_generation,
                                 monitor_id, native_id, proof_generation, observed_at = statement_timestamp())
                FROM identity_provider p, LATERAL capture_repository_observations(981101, p.id, NULL) c
                WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com'
                """, String.class));
            assertThat(capture).isEqualTo("981101/0/0/1/981101/981120/4/t");
            var monitors = jdbc.queryForList("""
                SELECT m FROM identity_provider p, LATERAL monitors_of_repository(p.id, 981120) m
                WHERE p.type = 'GITHUB' AND p.server_url = 'https://github.com' ORDER BY m
                """, Long.class);
            assertThat(monitors).containsExactly(981101L, 981103L);
            assertThat(jdbc.queryForObject("SELECT scm_credential_is_active(981101, 0)", Boolean.class))
                    .isTrue();
            assertThat(jdbc.queryForObject("SELECT scm_credential_is_active(981101, 1)", Boolean.class))
                    .isFalse();
            checkProblem(jdbc, REFUSED, Store.OBSERVATION.rejected);
            checkProblem(jdbc, SUSPENDED, Store.OBSERVATION.accepted);
            jdbc.execute("SAVEPOINT before_observation");
            String observation = Store.OBSERVATION.run(jdbc, URL);
            jdbc.execute("ROLLBACK TO before_observation");
            String readers = Store.READERS.run(jdbc, URL);
            assertThat(observation).isEqualTo(Store.OBSERVATION.accepted);
            assertThat(readers).isEqualTo(Store.READERS.accepted);
            jdbc.update(DISCONNECT);
            assertThat(jdbc.queryForObject("SELECT scm_credential_is_active(981101, 0)", Boolean.class))
                    .isFalse();
            return List.of(
                    capture,
                    monitors.toString(),
                    observation,
                    readers,
                    Store.OBSERVATION.run(jdbc, URL),
                    Store.READERS.run(jdbc, URL));
        }));
    }

    // A problem also advances the access number. Supply the new number so that only the problem can refuse the store.
    private static void checkProblem(JdbcTemplate jdbc, String change, String expectedObservation) {
        jdbc.execute("SAVEPOINT healthy");
        jdbc.update(change);
        long access = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT repository_access_generation FROM connection WHERE id = 981101", Long.class));
        assertThat(Store.READERS.run(jdbc, URL, access)).as(change).isEqualTo(Store.READERS.rejected);
        assertThat(Store.OBSERVATION.run(jdbc, URL, access)).as(change).isEqualTo(expectedObservation);
        jdbc.execute("ROLLBACK TO healthy");
    }
}
