package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** The upgrade tells the row of a hidden contributor from a membership that ended, and stores the last end of the latter. */
@Tag("database")
class HiddenContributorMigrationTest {
    private enum Conversion {
        HIDDEN_CONTRIBUTOR(
                "-fix-hidden-contributor-is-no-member.xml", "1797937131458-3", "hidden-contributor-is-no-member"),
        LAST_END("-workspaces-send-and-recheck.xml", "1798076731021-3", "last-membership-end");

        private final String changelog;
        private final String changeSet;
        private final String seed;

        Conversion(String changelog, String changeSet, String seed) {
            this.changelog = changelog;
            this.changeSet = changeSet;
            this.seed = seed;
        }

        private String sql(String suffix) throws Exception {
            try (var input = Objects.requireNonNull(
                    HiddenContributorMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + seed + suffix))) {
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    /** Each seeded row with every column that the table has. */
    private static final String ROWS = """
            SELECT to_jsonb(m)::text FROM membership m WHERE workspace_id IN (979600, 979610, 979620)
            ORDER BY workspace_id, account_id""";

    /**
     * The conversion seed runs on each release an upgrade can start from: the starting schema (v1.0.0-rc.31), a later release
     * before this change set, and a release that already has it.
     */
    @ParameterizedTest
    @MethodSource("conversions")
    void shouldConvertExactlyTheSeededRows(Conversion conversion, String release) throws Exception {
        var owner = database("hidden_contributor_seed_");
        switch (release) {
            case "baseline" -> {
                try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                        var liquibase = liquibase(connection)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", conversion.changelog);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        // The seed turns the foreign keys off, which only a superuser may do.
        PracticeMigrationFixture.execute(superuser(owner), conversion.sql(".seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        // A second run of the conversion, as after a run that stopped before Liquibase recorded it, changes nothing.
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM databasechangelog WHERE id = '" + conversion.changeSet + "'");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, conversion.sql(".expect.sql"));
    }

    private static Stream<Arguments> conversions() {
        return Stream.of(Conversion.values())
                .flatMap(conversion ->
                        Stream.of("baseline", "before", "after").map(release -> Arguments.of(conversion, release)));
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepEveryRowAsItWasOnRollback(Conversion conversion) throws Exception {
        var owner = database("hidden_contributor_rollback_");
        PracticeMigrationFixture.upgradeBefore(owner, "prod", conversion.changelog);
        PracticeMigrationFixture.execute(superuser(owner), conversion.sql(".seed.sql"));
        var before = PracticeMigrationFixture.column(owner, ROWS);
        assertThat(before).isNotEmpty();
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", conversion.changelog);
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", conversion.changelog);
        }

        assertThat(PracticeMigrationFixture.column(owner, ROWS)).isEqualTo(before);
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
}
