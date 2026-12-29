package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class PracticeMigrationFixtureTest {

    @Test
    void shouldRefuseTemporaryTablesWhenTheOwnerUpgradesAnExistingDatabase() throws Exception {
        String name = "upgrade_owner_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);

        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-refactor-lean-accounts.xml");

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute("CREATE TEMP TABLE migration_probe (id bigint)"))
                    .isInstanceOfSatisfying(
                            SQLException.class,
                            failure -> assertThat(failure.getSQLState()).isEqualTo("42501"));
        }
    }
}
