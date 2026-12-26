package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.cfg.Configuration;
import org.hibernate.type.format.jackson.Jackson3JsonFormatMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class OpenItemReviewMigrationTest {
    private static final String CHANGELOG = "-fix-end-open-reviews-without-a-job.xml";

    @Test
    void shouldEndOnlyOpenItemReviewsWithoutJobsWhenUpgrading() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        var source = new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password());
        var jdbc = new JdbcTemplate(source);
        var queued = UUID.randomUUID();
        var trial = UUID.randomUUID();
        var scan = UUID.randomUUID();
        var finished = UUID.randomUUID();
        var writing = UUID.randomUUID();
        var withJob = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review(id, workspace_id, item_id, item_version, kind, origin, ordered_at, version_kind, audience, status, completed_at)
                VALUES (?, 992101, 4, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'QUEUED', NULL),
                       (?, 992101, 4, 'v1', 'ITEM', 'TRIAL', now(), 'ITEM_REVISION', 'OPERATIONAL', 'RUNNING', NULL),
                       (?, 992101, 1, 'head', 'SCAN', 'REQUEST', now(), 'REPOSITORY_COMMIT', 'OPERATIONAL', 'QUEUED', NULL),
                       (?, 992101, 4, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'COMPLETE', now()),
                       (?, 992101, 4, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'RUNNING', NULL),
                       (?, 992101, 4, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'RUNNING', NULL)
                """, queued, trial, scan, finished, withJob, writing);
        jdbc.update("""
                INSERT INTO review_job(id, review_id, workspace_id, status, run_id, attempt, processing_status, trace_id,
                    input, config_snapshot, submitted_at, started_at, completed_at)
                VALUES (gen_random_uuid(), ?, 992101, 'COMPLETED', ?, 0, 'DONE', 'trace', '{}', '{}', now(), now(), now())
                """, withJob, RuntimeJobTestData.insertRun(jdbc, 992101, withJob, "COMPLETED", 0));
        jdbc.update("""
                INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, level, status)
                VALUES (?, 992101, 992121, 992131, 'ITEM', 'QUEUED'),
                       (?, 992101, 992121, 992131, 'ITEM', 'RUNNING'),
                       (?, 992101, 992401, 992411, 'ITEM', 'READY')
                """, queued, trial, trial);
        jdbc.update("""
                INSERT INTO review_item(review_id, workspace_id, practice_id, item_id, item_version, state, reason, detail)
                VALUES (?, 992101, 992121, 4, 'v1', 'LISTED', NULL, '{"developerId":42}'),
                       (?, 992101, 992121, 4, 'v1', 'STAGED', NULL, NULL),
                       (?, 992101, 992401, 4, 'v1', 'WITHHELD', 'quote_unverified', NULL)
                """, queued, trial, trial);
        jdbc.update("""
                INSERT INTO review_feedback(id, workspace_id, review_id, audience, state)
                VALUES (gen_random_uuid(), 992101, ?, 'WORK', 'OPEN'),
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

        // The deferred scope check allows only the reviewed item at commit. Exercise the decision over
        // several memberships before that check, then roll back to the rows that an upgrade can see.
        var statement = PracticeMigrationFixture.statement(CHANGELOG, 1);
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            jdbc.update("""
                    INSERT INTO review_item(review_id, workspace_id, practice_id, item_id, item_version, state, reason)
                    VALUES (?, 992101, 992401, 3, 'v1', 'LISTED', NULL),
                           (?, 992101, 992121, 5, 'v1', 'WITHHELD', 'NOT_RUN'),
                           (?, 992101, 992121, 3, 'v1', 'WITHHELD', 'SOURCES_MOVED')
                    """, trial, queued, queued);
            jdbc.execute(statement);
            assertThat(jdbc.queryForList("""
                    SELECT status || '/' || coalesce(reason, '-') FROM review_practice
                    WHERE workspace_id = 992101 AND ((review_id = ? AND practice_id = 992401)
                        OR (review_id = ? AND practice_id = 992121))
                    """, String.class, trial, queued))
                    .containsExactlyInAnyOrder("DONE/-", "WITHHELD/SOURCES_MOVED");
        });

        PostgreSQLTestContainer.migrateDatabase(database, "prod");

        assertThat(jdbc.queryForList("""
                SELECT state FROM review_item WHERE workspace_id = 992101 AND review_id = ? AND practice_id = 992121
                  AND staged_attempt IS NULL AND staged_payload IS NULL
                """, String.class, trial)).containsExactly("WITHHELD");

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
            assertThat(Objects.requireNonNull(session.find(Review.class, scan)).getStatus())
                    .isEqualTo(ReviewStatus.QUEUED);
            assertThat(Objects.requireNonNull(session.find(Review.class, finished))
                            .getStatus())
                    .isEqualTo(ReviewStatus.COMPLETE);
            assertThat(Objects.requireNonNull(session.find(Review.class, withJob))
                            .getStatus())
                    .isEqualTo(ReviewStatus.RUNNING);
        }
        assertThat(jdbc.queryForList("""
                SELECT p.status || '/' || coalesce(p.reason, '-') || '/' || i.state || '/' || i.reason
                FROM review_practice p JOIN review_item i USING (workspace_id, review_id, practice_id)
                WHERE p.workspace_id = 992101 AND p.review_id IN (?, ?)
                """, String.class, queued, trial))
                .containsExactlyInAnyOrder(
                        "WITHHELD/CANCELLED/WITHHELD/CANCELLED",
                        "WITHHELD/CANCELLED/WITHHELD/CANCELLED",
                        "DONE/-/WITHHELD/quote_unverified");
        assertThat(jdbc.queryForList("""
                SELECT i.detail->>'developerId' FROM review_item i JOIN review r ON r.id = i.review_id
                WHERE i.workspace_id = 992101 AND i.review_id = ? AND i.attempted_at = r.completed_at
                  AND i.detail->>'withholdingMessage' IS NOT NULL
                """, String.class, queued)).containsExactly("42");
        assertThat(jdbc.queryForList("""
                SELECT reason FROM review_feedback WHERE workspace_id = 992101 AND review_id = ? AND state = 'SILENT'
                """, String.class, queued)).containsExactly("NO_FEEDBACK");
    }
}
