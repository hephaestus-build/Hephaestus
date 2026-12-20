package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** The upgrade stores when it ran, so that later reviews read no review from before it. */
@Tag("database")
class PrivateHistoryCutMigrationTest {
    private static final String CHANGELOG = "20261220205213-fix-private-history-cut.xml";

    @Test
    void shouldStoreTheTimeOfTheUpgradeOnAnInstanceWithAReview() throws Exception {
        var database = database();
        sql(
                database,
                jdbc -> new SchemaRowSeeder(jdbc)
                        .insert(
                                "review",
                                Map.of(
                                        "id",
                                        UUID.randomUUID(),
                                        "kind",
                                        "ITEM",
                                        "origin",
                                        "REQUEST",
                                        "status",
                                        "RUNNING",
                                        "version_kind",
                                        "ITEM_REVISION",
                                        "audience",
                                        "PERSONAL")));
        sql(
                database,
                jdbc -> assertThat(jdbc.update(
                                "UPDATE instance_settings SET silent_mode_engaged = FALSE, operator_name = 'Operator'"))
                        .isOne());

        migrate(database);

        assertThat(
                        read(
                                database,
                                "SELECT review_history_since BETWEEN now() - interval '1 hour' AND now() FROM instance_settings"))
                .containsExactly("t");
        assertThat(read(database, "SELECT silent_mode_engaged || ':' || operator_name FROM instance_settings"))
                .as("the other settings stay")
                .containsExactly("false:Operator");
    }

    @Test
    void shouldStoreNoTimeOnAnInstanceWithoutAReview() throws Exception {
        var database = database();

        migrate(database);

        assertThat(read(database, "SELECT id || ':' || (review_history_since IS NULL) FROM instance_settings"))
                .containsExactly("1:true");
    }

    private static List<@Nullable String> read(TestDatabase database, String sql) {
        return PracticeMigrationFixture.column(database, sql);
    }

    private interface Statements {
        void on(JdbcTemplate jdbc);
    }

    private static void sql(TestDatabase database, Statements statements) throws Exception {
        try (var connection =
                DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET session_replication_role = 'replica'");
            statements.on(jdbc);
        }
    }

    private static TestDatabase database() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "history_cut_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        return database;
    }

    private static void migrate(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }
}
