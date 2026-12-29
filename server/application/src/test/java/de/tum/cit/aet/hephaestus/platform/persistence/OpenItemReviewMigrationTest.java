package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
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
import org.hibernate.cfg.Configuration;
import org.hibernate.type.format.jackson.Jackson3JsonFormatMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class OpenItemReviewMigrationTest {
    private static final String CHANGELOG = "-fix-end-open-reviews-without-a-job.xml";

    private static String seed(String suffix) throws Exception {
        try (var input = Objects.requireNonNull(OpenItemReviewMigrationTest.class.getResourceAsStream(
                "/db/cutover-seeds/open-item-reviews." + suffix + ".sql"))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"baseline", "after"})
    void shouldKeepTheExpectedReviewsWhenUpgradingFromEitherRelease(String release) throws Exception {
        var database = TestDatabaseCleanup.createDatabase(
                "item_reviews_" + UUID.randomUUID().toString().replace("-", ""));
        if ("baseline".equals(release)) {
            try (var connection =
                            DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                    var liquibase = new Liquibase(
                            "db/master.xml",
                            new ClassLoaderResourceAccessor(),
                            DatabaseFactory.getInstance()
                                    .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
                liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
            }
        } else {
            PostgreSQLTestContainer.migrateDatabase(database, "prod");
        }
        PracticeMigrationFixture.execute(database, seed("seed"));
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        PracticeMigrationFixture.execute(database, seed("expect"));
    }

    @Test
    void shouldEndOnlyOpenItemReviewsWithoutJobsWhenUpgrading() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        var jdbc = new JdbcTemplate(source);
        PracticeMigrationFixture.execute(database, seed("seed"));
        var queued = UUID.fromString("00000000-0000-4000-8000-000000978514");
        var trial = UUID.randomUUID();
        var scan = UUID.randomUUID();
        var writing = UUID.randomUUID();
        var withJob = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review(id, workspace_id, item_id, item_version, kind, origin, ordered_at, version_kind, audience, status, completed_at,
                    budget_usd)
                VALUES (?, 992101, 4, 'v1', 'TRIAL', 'TRIAL', now(), 'ITEM_REVISION', 'OPERATIONAL', 'RUNNING', NULL, NULL),
                       (?, 992101, 1, 'head', 'SCAN', 'REQUEST', now(), 'REPOSITORY_COMMIT', 'OPERATIONAL', 'QUEUED', NULL, 1),
                       (?, 992101, 4, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'RUNNING', NULL, NULL),
                       (?, 992101, 4, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'RUNNING', NULL, NULL)
                """, trial, scan, withJob, writing);
        jdbc.update("""
                INSERT INTO review_job(id, review_id, workspace_id, status, run_id, attempt, processing_status, trace_id,
                    input, config_snapshot, submitted_at, started_at, completed_at)
                VALUES (gen_random_uuid(), ?, 992101, 'COMPLETED', ?, 0, 'DONE', 'trace', '{}', '{}', now(), now(), now())
                """, withJob, RuntimeJobTestData.insertRun(jdbc, 992101, withJob, "COMPLETED", 0));
        jdbc.update("""
                INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, level, status)
                VALUES (?, 992101, 992121, 992131, 'ITEM', 'RUNNING'),
                       (?, 992101, 992401, 992411, 'ITEM', 'READY')
                """, trial, trial);
        jdbc.update("""
                INSERT INTO review_item(review_id, workspace_id, practice_id, item_id, item_version, state, reason, detail)
                VALUES (?, 992101, 992121, 4, 'v1', 'STAGED', NULL, NULL),
                       (?, 992101, 992401, 4, 'v1', 'WITHHELD', 'quote_unverified', NULL)
                """, trial, trial);
        jdbc.update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)
                VALUES (gen_random_uuid(), 978510, ?, 'WORK', 'OPEN'),
                       (gen_random_uuid(), 992101, ?, 'WORK', 'OPEN')
                """, queued, writing);
        jdbc.update("""
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at)
                VALUES (gen_random_uuid(), 992106, 'REVIEW_SEALED', 'PENDING', 992101, ?, gen_random_uuid(),
                    repeat('a', 64), now(), now())
                """, writing);

        jdbc.update("""
                UPDATE review_item SET staged_attempt = 1, staged_payload = '{"candidate":{}}'
                WHERE workspace_id = 992101 AND review_id = ? AND state = 'STAGED'
                """, trial);

        PracticeMigrationFixture.upgradeBefore(database, "prod", "-refactor-mentor-team-review-runner.xml");
        assertThat(jdbc.queryForObject("""
                SELECT detail->>'withholdingMessage' FROM review_item
                WHERE workspace_id = 978510 AND review_id = ? AND practice_id = 978512
                """, String.class, queued))
                .isEqualTo("The review ended before this practice was measured.");
        // The later upgrade refuses a pending event, so the release before it answers the event first.
        jdbc.update("""
                UPDATE mentor_event SET disposition = 'RECORDED', reason = 'NO_REQUEST'
                WHERE workspace_id = 992101 AND review_id = ?
                """, writing);
        // The engine change removes staging and ends even reviews with a job and scans.
        PracticeMigrationFixture.upgradeBefore(database, "prod", "-feat-review-call-journal.xml");
        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, scan))
                .isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, withJob))
                .isEqualTo("RUNNING");
        assertThat(jdbc.queryForList("""
                SELECT state FROM review_item WHERE workspace_id = 992101 AND review_id = ? AND practice_id = 992121
                  AND staged_attempt IS NULL AND staged_payload IS NULL
                """, String.class, trial)).containsExactly("WITHHELD");

        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        PracticeMigrationFixture.execute(database, seed("expect"));

        assertThat(jdbc.queryForList("""
                SELECT f.state FROM review_feedback f JOIN review r ON r.id = f.review_id
                WHERE f.workspace_id = 992101 AND f.review_id = ? AND r.status = 'CANCELLED'
                """, String.class, writing)).containsExactly("OPEN");

        var config = new Configuration().addAnnotatedClass(Review.class);
        config.getProperties().put("hibernate.connection.datasource", source);
        config.getProperties().put("hibernate.type.json_format_mapper", new Jackson3JsonFormatMapper(new JsonMapper()));
        try (var factory = config.buildSessionFactory();
                var session = factory.openSession()) {
            var ended = Objects.requireNonNull(session.find(Review.class, queued));
            assertThat(ended.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
            assertThat(ended.getStopReason()).isEqualTo(ReviewStopReason.CANCELLED);
            assertThat(ended.getCompletedAt()).isNotNull();
            assertThat(Objects.requireNonNull(session.find(Review.class, trial)).getStatus())
                    .isEqualTo(ReviewStatus.CANCELLED);
            for (var id : List.of(scan, withJob)) {
                var stopped = Objects.requireNonNull(session.find(Review.class, id));
                assertThat(stopped.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
                assertThat(stopped.getStopReason()).isEqualTo(ReviewStopReason.ENGINE_CHANGED);
            }
        }
        assertThat(jdbc.queryForList("""
                SELECT p.status || '/' || coalesce(p.reason, '-') || '/' || i.state || '/' || i.reason
                FROM review_practice p JOIN review_item i USING (workspace_id, review_id, practice_id)
                WHERE p.workspace_id = 992101 AND p.review_id = ?
                """, String.class, trial))
                .containsExactlyInAnyOrder("WITHHELD/CANCELLED/WITHHELD/CANCELLED", "DONE/-/WITHHELD/quote_unverified");
        assertThat(jdbc.queryForList("""
                SELECT reason FROM review_feedback WHERE workspace_id = 978510 AND review_id = ? AND state = 'SILENT'
                """, String.class, queued)).containsExactly("NO_FEEDBACK");
    }
}
