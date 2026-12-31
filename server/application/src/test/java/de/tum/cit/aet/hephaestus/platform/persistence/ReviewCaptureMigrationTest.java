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

    /** The seal removed the inputs before the worker stopped or handed the review to its feedback run. */
    @ParameterizedTest
    @ValueSource(strings = {"REVIEW", "REVIEW_COMPOSE"})
    void shouldDateASealedReviewWhoseJobIsStillOpen(String kind) throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-feat-feedback-workflow.xml");
        PracticeMigrationFixture.execute(owner, seed("review-capture.seed.sql"));
        PracticeMigrationFixture.execute(owner, """
            DO $$
            DECLARE
                job uuid := '00000000-0000-4000-8000-000000987408';
                measuring uuid := '00000000-0000-4000-8000-000000987407';
                feedback uuid := gen_random_uuid();
            BEGIN
                UPDATE review_job SET admission_attempt=0, admission_digest=repeat('a',64), attempt=0,
                    capture=(SELECT capture FROM review_job WHERE id='00000000-0000-4000-8000-000000987403')
                WHERE id=job;
                IF '%s' = 'REVIEW_COMPOSE' THEN
                    UPDATE agent_run SET state='ENDED', ended_at=now(), stop_reason='HANDED_OFF', leased_until=NULL
                    WHERE id=measuring;
                    INSERT INTO agent_run(id,workspace_id,kind,band,concurrency_key,state,available_at)
                    VALUES(feedback,987401,'REVIEW_COMPOSE','BATCH','review-capture-open','QUEUED',now()+interval '30 days');
                    UPDATE review_job SET status='QUEUED',run_id=feedback,handed_off_run_id=measuring WHERE id=job;
                END IF;
            END $$;
            """.formatted(kind));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, """
            DO $$
            BEGIN
                IF NOT EXISTS (SELECT FROM review_job WHERE id='00000000-0000-4000-8000-000000987408'
                    AND status='%s' AND capture->'manifest' IS NULL
                    AND capture #>> '{sourceSummary,capturedAt}' = '2026-08-03T00:00:00Z')
                THEN RAISE EXCEPTION 'A sealed review lost its capture time or kept the index';
                END IF;
            END $$;
            """.formatted(kind.equals("REVIEW") ? "CANCELLED" : "COMPLETED"));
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
