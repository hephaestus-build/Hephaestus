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
class RefusedAppMigrationTest {
    private static final String CHANGELOG = "-feat-refused-app-is-a-problem.xml";
    private static final String REPORT = """
            UPDATE connection SET problems = '{"PROVIDER_REFUSED": {"since": null, "revision": 2},
                "WEBHOOK_HTTP_ERROR": {"since": null, "revision": 1}}' WHERE id = 981701
            """;

    @Test
    void shouldStoreARefusedAppAndLeaveNothingThatThePreviousReleaseCannotRead() throws Exception {
        String name = "refused_app_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (981701, 'refused-app', 'Refused', 'refused', 'ORG', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin,
                                       gitlab_group_id, credentials_encrypted, credentials_alg,
                                       credentials_key_version)
                VALUES (981701, 981701, 'GITLAB', 'https://gitlab.com', 'ACTIVE', '{"mode":"GITLAB"}',
                    'https://gitlab.com', 'https://gitlab.com', 981701, '\\xabcd', 'AES-GCM', 1);
                """);
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, REPORT))
                .hasStackTraceContaining("ck_connection_problems");

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.execute(owner, REPORT);
            PracticeMigrationFixture.execute(owner, """
                    INSERT INTO event_publication(id, listener_id, event_type, serialized_event, publication_date)
                    VALUES (gen_random_uuid(), 'refused-test', 'alert',
                        '{"connectionId":981701,"problem":"PROVIDER_REFUSED","recovered":false}', now());
                    INSERT INTO agent_action(id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                                             max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                    VALUES (gen_random_uuid(), 'EMAIL', 'refused-test', 'refused-test', 'v0:' || gen_random_uuid(),
                        'ADMITTED', '{"kind":"WORKSPACE_ALERT","event":{"accountId":1,"change":{"problem":"PROVIDER_REFUSED"}}}',
                        3, now(), now(), now(), 'PRESENT', 'NOTHING')
                    """);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, """
                            SELECT key FROM connection, jsonb_object_keys(problems) AS key WHERE id = 981701
                            """))
                    .as("the other problem stays")
                    .containsExactly("WEBHOOK_HTTP_ERROR");
            assertThat(PracticeMigrationFixture.column(owner, """
                            SELECT serialized_event::jsonb ->> 'problem' FROM event_publication
                            WHERE listener_id = 'refused-test'
                            UNION ALL SELECT payload #>> '{event,change,problem}' FROM agent_action
                            WHERE idempotency_key = 'refused-test'
                            """))
                    .as("the previous release can read each queued alert")
                    .containsExactly("CREDENTIAL_REFUSED", "CREDENTIAL_REFUSED");
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }
}
