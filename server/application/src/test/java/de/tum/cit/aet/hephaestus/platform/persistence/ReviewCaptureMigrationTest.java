package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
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

@Tag("database")
class ReviewCaptureMigrationTest {
    private static final String CHANGELOG = "-fix-review-capture-row.xml";

    /** The seed runs on the starting schema, on the schema just before this change, and on the present one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldKeepOnlyTheSourceSummaryAndOtherCaptureFields(String release) throws Exception {
        var owner = database();
        switch (release) {
            case "baseline" -> {
                try (var liquibase = liquibase(owner)) {
                    liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
                }
            }
            case "before" -> PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
            default -> PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, seed("review-capture.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        // A second run of each change set, as after a run that stopped before Liquibase recorded it, changes nothing.
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("review-capture.expect.sql"));
    }

    @Test
    void shouldHaltIfTheCaptureColumnIsMissing() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, "ALTER TABLE review_job RENAME COLUMN capture TO missing_capture");
        try (var liquibase = liquibase(owner)) {
            assertThatThrownBy(() -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Column public.review_job.capture does not exist");
        }
    }

    private static TestDatabase database() {
        String name = "review_capture_" + UUID.randomUUID().toString().replace("-", "");
        var database = TestDatabaseCleanup.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ReviewCaptureMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
