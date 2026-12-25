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

@Tag("database")
class PublicAddressMigrationTest {
    private static final String CHANGELOG = "-feat-public-address.xml";

    @Test
    void shouldHoldNothingInAnExistingRowAndRefuseARollbackThatWouldEndAHold() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("public_address");
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO instance_settings (id, silent_mode_engaged, version) VALUES (1, FALSE, 0)
                ON CONFLICT (id) DO NOTHING
                """);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT public_address IS NULL AND public_address_confirmed_at IS NULL AND NOT provider_changes_held
                    FROM instance_settings WHERE id = 1
                    """)).containsExactly("t");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database, "UPDATE instance_settings SET public_address_confirmed_at = now() WHERE id = 1"))
                    .hasStackTraceContaining("ck_instance_settings_public_address_confirmed");

            PracticeMigrationFixture.execute(
                    database, "UPDATE instance_settings SET provider_changes_held = TRUE WHERE id = 1");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Provider changes are held");
        }
    }
}
