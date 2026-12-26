package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("database")
class ActivityFirstEventIndexMigrationTest {
    private static final String CHANGELOG = "-perf-activity-first-event-index.xml";
    private static final String FIRST = "idx_activity_event_repository_first";
    private static final String BY_REPOSITORY = "idx_activity_event_repository_id";

    @Test
    void shouldReplaceTheIndexAgainWhenTheUpgradeStoppedOrWasRolledBack() throws Exception {
        String name = "activity_first_event_index";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        assertThat(validIndexes(owner)).containsExactly(BY_REPOSITORY);

        upgrade(owner);
        assertThat(validIndexes(owner)).containsExactly(FIRST);

        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        upgrade(owner);
        assertThat(validIndexes(owner)).containsExactly(FIRST);

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(validIndexes(owner)).containsExactly(BY_REPOSITORY);

        upgrade(owner);
        assertThat(validIndexes(owner)).containsExactly(FIRST);
    }

    private static List<@Nullable String> validIndexes(TestDatabase owner) {
        return PracticeMigrationFixture.column(
                owner,
                "SELECT indexrelid::regclass::text FROM pg_index WHERE indisvalid AND indexrelid IN (to_regclass('"
                        + FIRST + "'), to_regclass('" + BY_REPOSITORY + "'))");
    }

    private static void upgrade(TestDatabase owner) throws Exception {
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
