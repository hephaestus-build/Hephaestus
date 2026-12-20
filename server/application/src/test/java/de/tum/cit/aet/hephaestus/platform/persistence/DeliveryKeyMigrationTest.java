package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

@Tag("database")
class DeliveryKeyMigrationTest {
    private static final String CHANGELOG = "-feat-work-copy-delivery-key.xml";

    @Test
    void backfillsAnExistingActionAndRequiresUniqueKeysForInstanceActions() throws Exception {
        String databaseName = "delivery_key_migration";
        var database = PostgreSQLTestContainer.createDatabase(databaseName);
        PostgreSQLTestContainer.applyDatabaseRoles(databaseName);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        // Seed on a committing connection: Liquibase turns off autocommit on its own connection and rolls back
        // the open transaction when it takes its lock, which would drop a row inserted there.
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, state, max_attempts,
                    stop_reason, ended_at, created_at, updated_at, next_attempt_at)
                VALUES (gen_random_uuid(), 'EMAIL', 'old', 'old', 'DONE', 3,
                    'COMPLETED', now(), now(), now(), now())
                """);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(owner, "SELECT delivery_key FROM agent_action WHERE lane_key='old'"))
                .containsExactly("v0:old");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(owner, """
                        INSERT INTO agent_action
                            (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
                             created_at, updated_at, next_attempt_at)
                        VALUES (gen_random_uuid(), 'EMAIL', 'new', 'new', 'v0:old', 'ADMITTED', '{}', 3,
                            now(), now(), now())
                        """))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uk_agent_action_delivery_key");
    }
}
