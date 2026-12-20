package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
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
        updateThroughFloor(database, true);
        List<@Nullable String> history = jdbc(database).queryForList(HISTORY, String.class);
        assertThat(history).last().isEqualTo(floorRow());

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
        updateThroughFloor(database, false);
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

    /** Runs every change set up to the floor release's newest one, with or without that change set. */
    private static void updateThroughFloor(TestDatabase database, boolean withFloor) throws Exception {
        try (var liquibase = liquibase(database)) {
            var contexts = new Contexts("prod");
            var labels = new LabelExpression();
            var pending = liquibase.listUnrunChangeSets(contexts, labels);
            int floor = IntStream.range(0, pending.size())
                    .filter(index -> pending.get(index).getFilePath().endsWith(UpgradeFloor.FILE)
                            && pending.get(index).getId().equals(UpgradeFloor.ID))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(UpgradeFloor.FILE + " is not in the changelog"));
            liquibase.update(withFloor ? floor + 1 : floor, contexts, labels);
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
     * The migrate run mode, as the migration Job starts it. On the command line, the Liquibase credentials outrank the
     * SPRING_LIQUIBASE_* that the database job exports for its own PostgreSQL.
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
