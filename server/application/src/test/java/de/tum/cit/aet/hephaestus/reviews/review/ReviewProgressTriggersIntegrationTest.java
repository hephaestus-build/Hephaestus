package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** What the triggers of the review tables count and send. {@code ReviewProgressDatabaseTest} names their columns. */
class ReviewProgressTriggersIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewStagedPayloadRepository staged;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private Connection listener;
    private Scenario scenario;
    private long person;
    private Review review;

    @BeforeEach
    void listen() throws SQLException {
        scenario = data.scenario();
        person = Objects.requireNonNull(scenario.account().getId());
        review = data.continuingReview(scenario, person, 0, 2);
        var database = PostgreSQLTestContainer.application();
        listener = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        try (var statement = listener.createStatement()) {
            statement.execute("LISTEN review_progress");
        }
    }

    @AfterEach
    void close() throws SQLException {
        listener.close();
    }

    @Test
    void shouldRaiseTheRevisionOnceAndSendOneWakeForEachTransactionThatCommits() {
        long before = revision();
        transactions.executeWithoutResult(tx -> {
            jdbc.update("UPDATE review_practice SET status='RUNNING' WHERE review_id=?", review.getId());
            jdbc.update(
                    "UPDATE review_item SET state='WITHHELD', reason='CANCELLED' WHERE review_id=?", review.getId());
            tx.setRollbackOnly();
        });
        assertThat(revision()).isEqualTo(before);

        transactions.executeWithoutResult(tx -> {
            jdbc.update("UPDATE review_practice SET status='RUNNING' WHERE review_id=?", review.getId());
            jdbc.update(
                    "UPDATE review_item SET state='WITHHELD', reason='CANCELLED' WHERE review_id=?", review.getId());
        });

        assertThat(revision()).isEqualTo(before + 1);
        assertThat(wakes()).filteredOn(review.getId().toString()::equals).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE review_item SET attempted_at=now() WHERE review_id=?",
                "UPDATE review_practice SET status=status, reason=reason WHERE review_id=?",
                "UPDATE review SET cancel_requested=cancel_requested, checks=checks||'{\"probe\":1}' WHERE id=?"
            })
    void shouldStayQuietWhenNothingChangesThatAPageShows(String write) {
        long before = revision();

        assertThat(jdbc.update(write, review.getId())).isPositive();

        assertThat(revision()).isEqualTo(before);
        assertThat(wakes()).doesNotContain(review.getId().toString());
    }

    @Test
    void shouldSendOneWakeForAStatementThatChangesManyReviewsAndRaiseEachOfThem() {
        var orderedAt = Instant.now();
        for (int i = 0; i < 50; i++)
            data.activeReview(data.onOtherWork(scenario), person, ReviewStatus.QUEUED, orderedAt, null);
        assertThat(wakes()).contains(review.getId().toString());

        int changed = jdbc.update(
                "UPDATE review SET cancel_requested=true WHERE workspace_id=?",
                scenario.workspace().getId());

        assertThat(changed).isEqualTo(51);
        // Another test's review can send its own ID meanwhile.
        assertThat(wakes()).contains("*").doesNotContain(review.getId().toString());
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_progress p JOIN review r ON r.id=p.review_id"
                                + " WHERE r.workspace_id=? AND p.revision>0",
                        Integer.class,
                        scenario.workspace().getId()))
                .isEqualTo(51);
    }

    /** A deletion sends a wake, so an open page learns that its review is gone, and it leaves no revision behind. */
    @Test
    void shouldLeaveNoRevisionWhenTheReviewIsDeletedWithOrWithoutItsRowsFirst() {
        var whole = data.activeReview(data.onOtherWork(scenario), person, ReviewStatus.QUEUED, Instant.now(), null);
        wakes();

        transactions.executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM review_job WHERE review_id=?", review.getId());
            jdbc.update("DELETE FROM review_item WHERE review_id=?", review.getId());
            jdbc.update("DELETE FROM review_practice WHERE review_id=?", review.getId());
            jdbc.update("DELETE FROM review WHERE id=?", review.getId());
        });
        jdbc.update("DELETE FROM review WHERE id=?", whole.getId());

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_progress WHERE review_id IN (?,?)",
                        Integer.class,
                        review.getId(),
                        whole.getId()))
                .isZero();
        assertThat(wakes()).contains(review.getId().toString(), whole.getId().toString());
    }

    /** The cleanup takes the review before its items, as an attempt does, and never waits for one. */
    @Test
    void shouldCleanTheReviewsThatNoAttemptHoldsAndLeaveTheBusyOneToTheNextRun() throws Exception {
        var other = data.continuingReview(data.onOtherWork(scenario), person, 0, 1);
        for (var expired : List.of(review, other)) jdbc.update("""
                    UPDATE review_item SET staged_payload=jsonb_build_object('digest','d','evidence',
                        jsonb_build_object('expiresAt',(now()-interval '1 second')::text)) WHERE review_id=?
                    """, expired.getId());
        var attempt = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM review WHERE id=? FOR UPDATE", review.getId()));
        try {
            assertThat(clean(1000)).isPositive();
            assertThat(unexpired(other.getId())).isZero();
            assertThat(unexpired(review.getId())).as("the busy review").isEqualTo(2);
        } finally {
            attempt.commitAfter(CompletableFuture.completedFuture(null));
        }

        clean(1000);

        assertThat(unexpired(review.getId())).isZero();
    }

    private int clean(int limit) {
        return Objects.requireNonNull(transactions.execute(tx -> staged.discardUnusable(Instant.now(), limit)));
    }

    /** The items whose expired evidence the cleanup has not removed. */
    private int unexpired(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM review_item WHERE review_id=? AND staged_payload->'evidence'->>'expiresAt' IS NOT NULL",
                Integer.class,
                id));
    }

    private long revision() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT revision FROM review_progress WHERE review_id=?", Long.class, review.getId()));
    }

    /** What the channel sent since the last call. A committed notification reaches the session with its next answer. */
    private List<String> wakes() {
        try (var statement = listener.createStatement()) {
            statement.execute("SELECT 1");
            var arrived = listener.unwrap(PGConnection.class).getNotifications();
            var payloads = new ArrayList<String>();
            if (arrived != null) for (var notification : arrived) payloads.add(notification.getParameter());
            return payloads;
        } catch (SQLException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
