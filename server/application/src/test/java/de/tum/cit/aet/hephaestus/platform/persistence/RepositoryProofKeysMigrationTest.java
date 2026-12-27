package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class RepositoryProofKeysMigrationTest {
    private static final String CHANGELOG = "-refactor-repository-proof-keys.xml";
    private static final String STORED = """
        SELECT id || ' ' || visibility_class || ' ' || proof_state || ' ' || proof_reason
            || CASE WHEN public_observation_at IS NOT NULL THEN ' public' ELSE '' END
        FROM repository_to_monitor WHERE id BETWEEN 971701 AND 971706 ORDER BY id
        """;
    private static final String COUNTED = STORED.replace("SELECT id", "SELECT monitor_id")
            .replace("repository_to_monitor WHERE id", "repository_proof WHERE monitor_id")
            .replace("ORDER BY id", "ORDER BY monitor_id");
    private static final String READERS = "SELECT repository_to_monitor_id::text FROM resource_reader ORDER BY 1";
    private static final String KEYED =
            "SELECT id::text FROM repository_to_monitor WHERE proof_connection_id = workspace_id ORDER BY id";
    /** The functions and triggers of the previous release, which a rollback must give back as they were. */
    private static final String CODE = """
        SELECT pg_get_functiondef(oid) FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND proname IN (
            'store_repository_observation', 'store_repository_readers', 'capture_repository_observations',
            'invalidate_repository_confirmations', 'keep_repository_sync_problem')
        UNION ALL SELECT pg_get_triggerdef(oid) FROM pg_trigger
        WHERE tgrelid IN ('public.connection'::regclass, 'public.repository_to_monitor'::regclass) AND NOT tgisinternal
        UNION ALL SELECT pg_get_viewdef('public.workspace_source_provider'::regclass)
        ORDER BY 1
        """;

    @Test
    void shouldKeepOnlyTheProofsThatCountBeforeAndAfterTheUpgradeAndAfterTheRollback() throws Exception {
        String name = "repository_proof_keys_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        // 1: readers listed. 2: refused credential. 3: public. 4: no connection. 5: readers cannot be listed.
        // 6: unavailable.
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            SELECT id, 'proofs-' || id, 'Proofs', 'proofs', 'ORG', 'ACTIVE' FROM generate_series(971701, 971706) AS id;
            INSERT INTO identity_provider(type, server_url) VALUES ('GITLAB', 'https://gitlab.com') ON CONFLICT DO NOTHING;
            INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin,
                                   gitlab_group_id)
            SELECT id, id, 'GITLAB', id::text, 'ACTIVE', '{"mode":"GITLAB"}', 'https://gitlab.com',
                'https://gitlab.com', id
            FROM unnest(ARRAY[971701, 971702, 971703, 971705, 971706]) AS id;
            INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner, native_id)
            SELECT id, id, '[]', 'group/project', id FROM generate_series(971701, 971706) AS id;
            UPDATE repository_to_monitor SET visibility_class = 'RESTRICTED', proof_state = 'PROVEN',
                proof_reason = 'READERS_LISTED', readers_synced_at = now() WHERE id IN (971701, 971702);
            UPDATE repository_to_monitor SET public_observation_at = now(), repository_visibility_confirmed_at = now()
            WHERE id = 971703;
            UPDATE repository_to_monitor SET proof_state = 'FAILED', proof_reason = 'READERS_NOT_LISTABLE' WHERE id = 971705;
            UPDATE repository_to_monitor SET proof_state = 'FAILED', proof_reason = 'RESOURCE_UNAVAILABLE',
                unavailable_since = now() WHERE id = 971706;
            INSERT INTO resource_reader(workspace_id, repository_to_monitor_id, provider_id, reader_native_id)
            SELECT m.id, m.id, p.id, 7 FROM repository_to_monitor m, identity_provider p
            WHERE m.id IN (971701, 971702) AND p.type = 'GITLAB' AND p.server_url = 'https://gitlab.com';
            UPDATE connection SET problems = '{"CREDENTIAL_REFUSED":{"revision":1}}' WHERE id = 971702;
            """);
        var stored = PracticeMigrationFixture.column(owner, STORED);
        assertThat(stored)
                .containsExactly(
                        "971701 RESTRICTED PROVEN READERS_LISTED",
                        "971702 UNPROVEN FAILED CREDENTIAL_REVOKED",
                        "971703 UNPROVEN PENDING AWAITING_READERS public",
                        "971704 UNPROVEN PENDING AWAITING_READERS",
                        "971705 UNPROVEN FAILED READERS_NOT_LISTABLE",
                        "971706 UNPROVEN FAILED RESOURCE_UNAVAILABLE");
        var code = PracticeMigrationFixture.column(owner, CODE);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, STORED)).isEqualTo(stored);
            assertThat(PracticeMigrationFixture.column(owner, COUNTED)).isEqualTo(stored);
            assertThat(PracticeMigrationFixture.column(owner, READERS)).containsExactly("971701");

            // The credential works again and the first connection ends, without an event.
            PracticeMigrationFixture.execute(owner, """
                UPDATE connection SET problems = '{}' WHERE id = 971702;
                UPDATE connection SET state = 'DISCONNECTED', lifecycle_generation = lifecycle_generation + 1
                WHERE id = 971701;
                """);
            assertThat(PracticeMigrationFixture.column(owner, COUNTED))
                    .startsWith("971701 UNPROVEN PENDING AWAITING_READERS", "971702 UNPROVEN PENDING AWAITING_READERS");
            assertThat(PracticeMigrationFixture.column(owner, KEYED)).contains("971701", "971703", "971705", "971706");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, CODE)).isEqualTo(code);
            assertThat(PracticeMigrationFixture.column(owner, STORED))
                    .as("the previous release reads the columns, so they hold what counted last")
                    .containsExactly(
                            "971701 UNPROVEN PENDING AWAITING_READERS",
                            "971702 UNPROVEN PENDING AWAITING_READERS",
                            "971703 UNPROVEN PENDING AWAITING_READERS public",
                            "971704 UNPROVEN PENDING AWAITING_READERS",
                            "971705 UNPROVEN FAILED READERS_NOT_LISTABLE",
                            "971706 UNPROVEN FAILED RESOURCE_UNAVAILABLE");
            assertThat(PracticeMigrationFixture.column(owner, READERS)).isEmpty();
        }
    }

    /** No provider belongs to the server of the connection, so the new view would show a proof that counted as ended. */
    @Test
    void shouldStopWithoutAChangeWhenAProofThatCountedWouldNotCountAnymore() throws Exception {
        String name = "repository_proof_stop_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
            VALUES (971701, 'proofs-971701', 'Proofs', 'proofs', 'ORG', 'ACTIVE');
            INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin,
                                   gitlab_group_id)
            VALUES (971701, 971701, 'GITLAB', '971701', 'ACTIVE', '{"mode":"GITLAB"}', 'https://gitlab.example.test',
                'https://gitlab.example.test', 971701);
            INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner, native_id)
            VALUES (971701, 971701, '[]', 'group/project', 971701);
            UPDATE repository_to_monitor SET visibility_class = 'RESTRICTED', proof_state = 'PROVEN',
                proof_reason = 'READERS_LISTED', readers_synced_at = now() WHERE id = 971701;
            """);
        var stored = PracticeMigrationFixture.column(owner, STORED);
        var code = PracticeMigrationFixture.column(owner, CODE);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("1 proofs of repository access counted before, and 0 count now");
        }
        assertThat(PracticeMigrationFixture.column(owner, STORED)).isEqualTo(stored);
        assertThat(PracticeMigrationFixture.column(owner, CODE)).isEqualTo(code);
    }
}
