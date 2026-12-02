package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;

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
class SandboxAddressMigrationTest {
    private static final String CHANGELOG = "-sandbox-token-address.xml";

    @Test
    void shouldRetireReadySandboxesWhenApplyingTheAddressBinding() throws Exception {
        String name = "sandbox_address_" + UUID.randomUUID().toString().replace("-", "");
        var administrator = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var database = PostgreSQLTestContainer.asOwner(administrator);
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        UUID requested = UUID.randomUUID();
        UUID ready = UUID.randomUUID();
        UUID deleting = UUID.randomUUID();
        PracticeMigrationFixture.execute(database, """
                INSERT INTO agent_sandbox (id, kind, subject_key, claim_name, state, shutdown_at)
                VALUES ('%1$s', 'DRAFT_REPORT', 'draft:%1$s:1', 'agent-%1$s', 'REQUESTED', now() + interval '1 hour'),
                       ('%2$s', 'DRAFT_REPORT', 'draft:%2$s:1', 'agent-%2$s', 'READY', now() + interval '1 hour'),
                       ('%3$s', 'DRAFT_REPORT', 'draft:%3$s:1', 'agent-%3$s', 'DELETING', now() + interval '1 hour');
                """.formatted(requested, ready, deleting));
        String retired = "SELECT state FROM agent_sandbox WHERE id = '" + ready + "'";

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                            SELECT state || '/' || claim_name
                              FROM agent_sandbox WHERE id IN ('%1$s','%2$s','%3$s') AND address IS NULL
                            """.formatted(requested, ready, deleting)))
                    .containsExactlyInAnyOrder(
                            "REQUESTED/agent-" + requested, "DELETING/agent-" + ready, "DELETING/agent-" + deleting);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, retired)).containsExactly("DELETING");
            PracticeMigrationFixture.execute(
                    database, "UPDATE agent_sandbox SET state = 'READY' WHERE id = '" + requested + "'");
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT state FROM agent_sandbox WHERE id = '" + requested + "'"))
                    .containsExactly("READY");
        }
    }
}
