package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class GitLabTokenHolderMigrationTest {
    private static final String CHANGELOG = "-feat-one-workspace-per-gitlab-token.xml";
    private static final String INDEX = "uq_connection_one_active_holder_per_token";
    private static final String CREDENTIALS =
            "SELECT id || ' ' || state || ' ' || encode(credentials_encrypted, 'hex') FROM connection ORDER BY id";
    private static final String SHARED = "{\"CREDENTIAL_SHARED\": {\"since\": null, \"revision\": 1}}";

    @Test
    void shouldUpgradeWhileTwoWorkspacesHoldOneTokenAndAllowNoOther() throws Exception {
        String name = "gitlab_token_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                SELECT id, 'token-' || id, 'Token', 'token', 'ORG', 'ACTIVE' FROM generate_series(981601, 981603) AS id;
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin,
                                       gitlab_group_id, credentials_encrypted, credentials_alg,
                                       credentials_key_version)
                SELECT id, id, 'GITLAB', 'https://gitlab.com', 'ACTIVE', '{"mode":"GITLAB"}', 'https://gitlab.com',
                    'https://gitlab.com', id, '\\xabcd', 'AES-GCM', 1
                FROM generate_series(981601, 981603) AS id;
                """);
        var before = PracticeMigrationFixture.column(owner, CREDENTIALS);
        assertThat(before).hasSize(3).allMatch(row -> row != null && row.endsWith("ACTIVE abcd"));

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, CREDENTIALS)).isEqualTo(before);

            // The server reports the pair and names its token afterwards.
            name(owner, 981601, SHARED);
            name(owner, 981602, SHARED);
            name(owner, 981603, "{}");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            owner, "UPDATE connection SET problems = '{}' WHERE id = 981602"))
                    .hasStackTraceContaining(INDEX);
            PracticeMigrationFixture.execute(
                    owner, "UPDATE connection SET state = 'DISCONNECTED', problems = '{}' WHERE id = 981603");
            assertThatCode(() -> PracticeMigrationFixture.execute(
                            owner, "UPDATE connection SET problems = '{}' WHERE id = 981602"))
                    .as("a connection that ended holds no token")
                    .doesNotThrowAnyException();

            PracticeMigrationFixture.execute(owner, """
                    INSERT INTO event_publication(id, listener_id, event_type, serialized_event, publication_date)
                    VALUES (gen_random_uuid(), 'token-test', 'alert',
                        '{"connectionId":981601,"problem":"CREDENTIAL_SHARED","recovered":false}', now());
                    INSERT INTO agent_action(id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                                             max_attempts, next_attempt_at, created_at, updated_at)
                    VALUES (gen_random_uuid(), 'EMAIL', 'token-test', 'token-test', 'v0:' || gen_random_uuid(),
                        'ADMITTED', '{"kind":"WORKSPACE_ALERT","event":{"accountId":1,"change":{"problem":"CREDENTIAL_SHARED"}}}',
                        3, now(), now(), now())
                    """);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT DISTINCT problems::text FROM connection WHERE workspace_id >= 981601"))
                    .containsExactly("{}");
            assertThat(PracticeMigrationFixture.column(owner, """
                            SELECT serialized_event::jsonb ->> 'problem' FROM event_publication
                            WHERE listener_id = 'token-test'
                            UNION ALL SELECT payload #>> '{event,change,problem}' FROM agent_action
                            WHERE idempotency_key = 'token-test'
                            """))
                    .as("the previous release can read each queued alert")
                    .containsExactly("CREDENTIAL_EXPIRING", "CREDENTIAL_EXPIRING");
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static void name(TestDatabase owner, long id, String problems) {
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE connection SET problems = '%s', token_digest = repeat('a', 64) WHERE id = %d"
                        .formatted(problems, id));
    }
}
