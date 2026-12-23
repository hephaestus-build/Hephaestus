package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The migrate run upgrades a database from the floor release or later, and refuses an older one unchanged. */
@Tag("database")
class UpgradeFloorDatabaseTest {

    private static final String HISTORY =
            "SELECT filename || '::' || id || '::' || author FROM databasechangelog ORDER BY orderexecuted, id";

    @Test
    void shouldInstallWhenTheDatabaseIsNew() {
        TestDatabase database = emptyDatabase();

        assertThat(migrate(database)).isZero();

        assertThat(jdbc(database).queryForList(HISTORY, String.class)).contains(floorRow());
    }

    @Test
    void shouldUpgradeWhenTheDatabaseIsOnTheFloorRelease() throws Exception {
        TestDatabase database = emptyDatabase();
        installStartingSchema(database);
        // Such a database ran the change sets that the starting schema replaces, so it holds their checksums.
        assertThat(jdbc(database)
                        .update(
                                "UPDATE databasechangelog SET md5sum = '9:00000000000000000000000000000000' WHERE id IN (?, '1.0.0-audit')",
                                UpgradeFloor.ID))
                .isEqualTo(2);
        List<@Nullable String> history = jdbc(database).queryForList(HISTORY, String.class);
        assertThat(history).contains(floorRow());

        assertThat(migrate(database)).isZero();

        assertThat(jdbc(database).queryForList(HISTORY, String.class)).startsWith(history.toArray(String[]::new));
        try (var liquibase = liquibase(database)) {
            assertThat(liquibase.listUnrunChangeSets(new Contexts("prod"), new LabelExpression()))
                    .isEmpty();
        }
    }

    @Test
    void shouldRefuseWithoutChangesWhenTheDatabaseIsBelowTheFloorRelease() throws Exception {
        TestDatabase database = emptyDatabase();
        installStartingSchema(database);
        assertThat(jdbc(database).update("DELETE FROM databasechangelog WHERE id = ?", UpgradeFloor.ID))
                .isEqualTo(1);
        List<@Nullable String> history = jdbc(database).queryForList(HISTORY, String.class);
        assertThat(history).isNotEmpty().doesNotContain(floorRow());

        assertThatThrownBy(() -> migrate(database))
                .rootCause()
                .hasMessageContaining("This database is on a release before " + UpgradeFloor.RELEASE)
                .hasMessageContaining("The upgrade changed nothing")
                .hasMessageContaining("Upgrade to " + UpgradeFloor.RELEASE + " first");

        assertThat(jdbc(database).queryForList(HISTORY, String.class)).isEqualTo(history);
    }

    private static String floorRow() {
        return UpgradeFloor.FILE + "::" + UpgradeFloor.ID + "::hephaestus";
    }

    private static void installStartingSchema(TestDatabase database) throws Exception {
        try (var liquibase = liquibase(database)) {
            liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
        }
    }

    /** Liquibase on its own connection, which it closes with itself. */
    private static Liquibase liquibase(TestDatabase database) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance()
                        .findCorrectDatabaseImplementation(new JdbcConnection(DriverManager.getConnection(
                                database.jdbcUrl(), database.username(), database.password()))));
    }

    /**
     * The migrate run mode, as the migration Job starts it. On the command line, the Liquibase credentials outrank a
     * contributor's SPRING_LIQUIBASE_*.
     */
    private static int migrate(TestDatabase database) {
        return DatabaseMigration.run(new String[] {
            "--spring.profiles.active=prod," + DatabaseMigration.PROFILE,
            "--spring.liquibase.contexts=prod",
            "--spring.datasource.url=" + database.jdbcUrl(),
            "--spring.datasource.username=" + database.username(),
            "--spring.datasource.password=" + database.password(),
            "--spring.liquibase.user=" + database.username(),
            "--spring.liquibase.password=" + database.password(),
            "--hephaestus.security.encryption-key=" + TestSystemSecrets.DEFAULT_KEY,
            "--spring.main.banner-mode=off"
        });
    }

    private static TestDatabase emptyDatabase() {
        return PostgreSQLTestContainer.createDatabase(
                "upgrade_floor_" + UUID.randomUUID().toString().replace("-", ""));
    }

    private static JdbcTemplate jdbc(TestDatabase database) {
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }
}
