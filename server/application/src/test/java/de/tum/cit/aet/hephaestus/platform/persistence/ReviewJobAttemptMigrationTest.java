package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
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

/** A review job gets the number of its last attempt from the claims of its run. */
@Tag("database")
class ReviewJobAttemptMigrationTest {
    private static final String CHANGELOG = "-feat-review-job-attempt.xml";

    /** The attempt of the last claim of each job, as its run counts the claims. */
    private static final String READ_FROM_THE_RUN = """
            SELECT right(j.id::text, 2) || '|' || (r.lease_epoch - 1)
            FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.workspace_id = 976001 ORDER BY j.id
            """;

    private static final String READ_FROM_THE_JOB = """
            SELECT right(id::text, 2) || '|' || attempt FROM review_job WHERE workspace_id = 976001 ORDER BY id
            """;

    /** The seed runs on the starting schema, on the schema just before this change, and on the present one. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "before", "after"})
    void shouldGiveEachSeededJobTheNumberOfItsLastAttempt(String release) throws Exception {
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
        PracticeMigrationFixture.execute(
                owner, "after".equals(release) ? seedCurrentAttempt() : seed("review-job-attempt.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        // A second run of each change set, as after a run that stopped before Liquibase recorded it, changes nothing.
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, seed("review-job-attempt.expect.sql"));
    }

    @Test
    void shouldReadTheSameAttemptsBeforeAndAfterAndAgainAfterARollback() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, seed("review-job-attempt.seed.sql"));
        var read = PracticeMigrationFixture.column(owner, READ_FROM_THE_RUN);
        assertThat(read).hasSize(11);

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, READ_FROM_THE_JOB))
                    .isEqualTo(read);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(owner, READ_FROM_THE_RUN))
                    .isEqualTo(read);

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
        PracticeMigrationFixture.execute(owner, seed("review-job-attempt.expect.sql"));
    }

    @Test
    void shouldRefuseANumberBelowTheOneBeforeTheFirstClaim() throws Exception {
        var owner = database();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        PracticeMigrationFixture.execute(owner, seedCurrentAttempt());

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        owner, "UPDATE review_job SET attempt = -2 WHERE workspace_id = 976001"))
                .hasStackTraceContaining("ck_review_job_attempt");
    }

    private static TestDatabase database() {
        String name = "review_job_attempt_" + UUID.randomUUID().toString().replace("-", "");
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

    private static String seedCurrentAttempt() throws Exception {
        return seed("review-job-attempt.seed.sql").replace("'REVIEW_COMPOSE'", "'REVIEW'");
    }

    private static String seed(String filename) throws Exception {
        try (var input = Objects.requireNonNull(
                ReviewJobAttemptMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + filename))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
