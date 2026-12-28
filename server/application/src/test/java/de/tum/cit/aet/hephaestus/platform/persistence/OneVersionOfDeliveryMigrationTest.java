package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class OneVersionOfDeliveryMigrationTest {

    @Test
    void shouldCheckAStoredActionThatVariantAdmissionSkipped() throws Exception {
        String changelog = "-refactor-one-version-of-delivery.xml";
        String name = "one_delivery_version_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", changelog);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        try (var seed =
                Objects.requireNonNull(getClass().getResourceAsStream("/db/cutover-seeds/wanted-and-seen.seed.sql"))) {
            PracticeMigrationFixture.execute(database, new String(seed.readAllBytes(), StandardCharsets.UTF_8));
        }
        PracticeMigrationFixture.execute(database, """
                UPDATE agent_action
                SET restore_barrier_at = now(), restore_outcome = 'NOT_DECODED'
                WHERE workspace_id=983100 AND kind IN ('SLACK_NOTICE','MENTOR_EFFECT') AND state='ADMITTED'
                """);
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                SELECT DISTINCT kind||' '||restore_outcome||' '||(check_after IS NOT NULL)
                FROM agent_action
                WHERE workspace_id=983100 AND kind IN ('SLACK_NOTICE','MENTOR_EFFECT') AND state='ADMITTED'
                ORDER BY 1
                """))
                .containsExactly("MENTOR_EFFECT NOT_DECODED false", "SLACK_NOTICE PENDING true");
    }
}
