package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Objects;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Why a review job ended, and how its measurement ended, move from keys of its output into columns. */
@Tag("database")
class ReviewJobOutcomeMigrationTest {
    private static final String CHANGELOG = "-feat-review-job-outcome.xml";

    /** What the output says of each seeded job: a known outcome, whether a measurement ended badly, and its error. */
    private static final String READ_FROM_THE_OUTPUT = """
            SELECT concat_ws('|', right(id::text, 2),
                       CASE WHEN output ->> 'outcome' IN ('WORKSPACE_REFUSED', 'INSUFFICIENT_EVIDENCE',
                           'COMPOSITION_UNCONFIRMED', 'PROVIDER_UNAVAILABLE', 'AUTHORITY_CHANGED',
                           'PRACTICES_DISABLED', 'TEAM_AI_NOT_PERMITTED')
                           THEN output ->> 'outcome' ELSE '-' END,
                       COALESCE(jsonb_typeof(output -> 'measured') = 'object', false),
                       CASE WHEN jsonb_typeof(output #> '{measured,error}') = 'string'
                           THEN output #>> '{measured,error}' ELSE '-' END)
            FROM review_job WHERE workspace_id = 975001 ORDER BY id
            """;

    private static final String READ_FROM_THE_COLUMNS = """
            SELECT concat_ws('|', right(id::text, 2), COALESCE(outcome, '-'), measured_status IS NOT NULL,
                       COALESCE(measured_error, '-'))
            FROM review_job WHERE workspace_id = 975001 ORDER BY id
            """;

    /** The jobs whose values a released server wrote, and the empty output. */
    private static final String WELL_FORMED_OUTPUTS = """
            SELECT right(id::text, 2) || ' ' || COALESCE(output::text, 'none') FROM review_job
            WHERE workspace_id = 975001 AND right(id::text, 2)::int NOT BETWEEN 11 AND 16 ORDER BY id
            """;

    /** The seed runs on the starting schema, on the schema just before this change, and on the present one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldMoveEachSeededOutcomeAndMeasurementIntoItsColumns(String release) throws Exception {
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
        PracticeMigrationFixture.execute(owner, seed("review-job-outcome.seed.sql"));

        if (release.equals("before")) {
            // A second run of each change set, as after a run that stopped before Liquibase recorded it, changes
            // nothing.
            try (var liquibase = liquibase(owner)) {
                PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            }
            PracticeMigrationFixture.execute(
                    owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        }
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("review-job-outcome.expect.sql"));
    }

    @Test
    void shouldKeepWhatTheOutputSaidAndRestoreItOnRollback() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, seed("review-job-outcome.seed.sql"));
        List<@Nullable String> read = PracticeMigrationFixture.column(owner, READ_FROM_THE_OUTPUT);
        List<@Nullable String> stored = PracticeMigrationFixture.column(owner, WELL_FORMED_OUTPUTS);
        assertThat(read).hasSize(19);

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, READ_FROM_THE_COLUMNS))
                    .isEqualTo(read);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, WELL_FORMED_OUTPUTS))
                    .isEqualTo(stored);
            assertThat(PracticeMigrationFixture.column(owner, READ_FROM_THE_OUTPUT))
                    .isEqualTo(read);

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        PracticeMigrationFixture.execute(owner, seed("review-job-outcome.expect.sql"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "outcome = 'ANOTHER_OUTCOME'",
                "measured_status = 'COMPLETED'",
                "measured_status = NULL, measured_error = 'It stopped.'"
            })
    void shouldRefuseAValueThatTheServerCannotRead(String change) throws Exception {
        var owner = database();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, seed("review-job-outcome.seed.sql"));

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner, "UPDATE review_job SET " + change + " WHERE workspace_id = 975001"))
                .hasStackTraceContaining("ck_review_job_");
    }

    private static TestDatabase database() {
        String name = "review_job_outcome_" + UUID.randomUUID().toString().replace("-", "");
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
                ReviewJobOutcomeMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
