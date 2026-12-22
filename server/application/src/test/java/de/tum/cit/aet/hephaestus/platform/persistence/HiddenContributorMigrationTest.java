package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The upgrade tells the row of a hidden contributor from a membership that ended. */
@Tag("database")
class HiddenContributorMigrationTest {
    private static final String CHANGELOG = "-fix-hidden-contributor-is-no-member.xml";
    private static final String CONVERSION = "'1797937131458-2'";
    private static final String SEED = "hidden-contributor-is-no-member";

    /**
     * The conversion seed runs on each release an upgrade can start from: the 1.0 baseline (v1.0.0-rc.1), a later release
     * before this change set, and a release that already has it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldMarkOnlyTheRowsOfPeopleWhoNeverWereMembers(String release) throws Exception {
        var owner = database("hidden_contributor_seed_");
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = liquibase(connection)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        // The seed turns the foreign keys off, which only a superuser may do.
        PracticeMigrationFixture.execute(superuser(owner), sql(".seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        // A second run of the conversion, as after a run that stopped before Liquibase recorded it, changes nothing.
        PracticeMigrationFixture.execute(owner, "DELETE FROM databasechangelog WHERE id IN (" + CONVERSION + ")");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, sql(".expect.sql"));
    }

    @Test
    void shouldKeepEveryRowOnRollback() throws Exception {
        var owner = database("hidden_contributor_rollback_");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(superuser(owner), sql(".seed.sql"));
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT count(*)::text FROM membership WHERE workspace_id IN (979600, 979610)"))
                .containsExactly("9");
        assertThat(PracticeMigrationFixture.column(owner, """
                        SELECT count(*)::text FROM information_schema.columns
                        WHERE table_name = 'membership' AND column_name = 'never_joined'""")).containsExactly("0");
    }

    private static TestDatabase database(String prefix) {
        String name = prefix + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    /** The same database as {@code database}, as the container's superuser. */
    private static TestDatabase superuser(TestDatabase database) {
        var administrator = PostgreSQLTestContainer.administrator();
        return new TestDatabase(database.jdbcUrl(), administrator.username(), administrator.password());
    }

    private static String sql(String suffix) throws Exception {
        try (var input = Objects.requireNonNull(
                HiddenContributorMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + SEED + suffix))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
