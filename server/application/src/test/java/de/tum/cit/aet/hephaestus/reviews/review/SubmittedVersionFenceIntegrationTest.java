package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.EndedVersionAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The write fence of an ended submitted version (ADR 0165): what a write holds, and what it ends. */
class SubmittedVersionFenceIntegrationTest extends AbstractResultAdmissionIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewWriteGuard guard;

    @Autowired
    private EndedVersionAssignments assignments;

    @Autowired
    private ItemRepository items;

    @Autowired
    private SubmittedBaseline baseline;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewClosure closure;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private BoardStorageData boards;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    /** A transaction of the tables' owner, which alone deletes a captured version with SQL. */
    private final TransactionTemplate ownerTransactions =
            new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));

    private Scenario course;
    private Scenario board;
    private long workspace;
    private long developer;
    private long boardId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
        developer = Objects.requireNonNull(course.account().getId());
        boardId = BoardRows.board(workspace);
        var item = items.findById(boards.item(course.workspace(), boardId)).orElseThrow();
        board = new Scenario(course.workspace(), course.account(), course.practice(), item);
    }

    @Test
    void shouldLetAWriteGoOnOnlyWhileTheSubmittedVersionStands() {
        UUID standing = submitted(version()).review().getId();
        UUID deletedVersion = version();
        UUID deleted = submitted(deletedVersion).review().getId();
        UUID expiredVersion = version();
        UUID expired = submitted(expiredVersion).review().getId();
        UUID unnamed = submitted(UUID.randomUUID()).review().getId();
        // A writer defect: a review of a board item that says it reads the revision of an item.
        UUID mislabelled = submitted(version()).review().getId();
        new BoardReviewRows(jdbc).audience(mislabelled, "ITEM_REVISION", ReviewAudience.PERSONAL);
        UUID otherWork =
                admissions.pending(course, Instant.now(), developer).review().getId();
        end(deletedVersion);
        boards.expire(expiredVersion);

        assertThat(ended(standing)).isFalse();
        assertThat(ended(otherWork)).isFalse();
        for (UUID refused : List.of(deleted, expired, unnamed, mislabelled))
            assertThat(ended(refused)).isTrue();
    }

    @Test
    void shouldMakeADeletionWaitForAWriteThatHoldsTheVersion() throws Exception {
        UUID version = version();
        UUID review = submitted(version).review().getId();
        var held = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var write = executor.submit(() -> transactions.executeWithoutResult(status -> {
                assertThat(guard.holdsEndedVersion(workspace, review)).isFalse();
                held.countDown();
                await(commit);
            }));
            try {
                assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
                var deletion = executor.submit(() -> end(version));
                assertThatThrownBy(() -> deletion.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                write.get(10, TimeUnit.SECONDS);
                deletion.get(10, TimeUnit.SECONDS);
            } finally {
                commit.countDown();
            }
        }

        assertThat(ended(review)).isTrue();
    }

    @Test
    void shouldMakeAWriteWaitForAnUncommittedDeletionAndSeeIt() throws Exception {
        UUID version = version();
        UUID review = submitted(version).review().getId();
        var deleted = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var deletion = executor.submit(() -> ownerTransactions.executeWithoutResult(status -> {
                end(version);
                deleted.countDown();
                await(commit);
            }));
            try {
                assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();
                var write = executor.submit(() -> ended(review));
                assertThatThrownBy(() -> write.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                deletion.get(10, TimeUnit.SECONDS);
                assertThat(write.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                commit.countDown();
            }
        }
    }

    @Test
    void shouldEndWhatTheAttemptHoldsOpenWithItsPracticeAndDropWhatItStaged() {
        var pending = submitted(version());
        UUID review = pending.review().getId();
        admissions.running(pending, 1);
        when(runtime.runtime(workspace, review))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        1,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "test-trace")))));
        jdbc.sql("UPDATE review_item SET state = 'STAGED', staged_attempt = 1, staged_payload ="
                        + " '{\"digest\":\"d\",\"candidate\":{\"summary\":\"a quote\"},\"evidence\":{}}'::jsonb"
                        + " WHERE review_id = :review")
                .param("review", review)
                .update();

        var withheld =
                transactions.execute(status -> assignments.withholdEndedVersion(workspace, review, pending.jobId(), 1));

        assertThat(withheld)
                .singleElement()
                .satisfies(item -> assertThat(item.reason()).isEqualTo("VERSION_UNAVAILABLE"));
        assertThat(count(
                        "review_item",
                        "state = 'WITHHELD' AND reason = 'VERSION_UNAVAILABLE'"
                                + " AND staged_payload IS NULL AND staged_attempt IS NULL",
                        review))
                .isOne();
        // Closure decides the practice from its members, so it stays open until the review ends.
        assertThat(count("review_practice", "status IN ('DONE', 'WITHHELD', 'FAILED')", review))
                .isZero();
        transactions.executeWithoutResult(status -> closure.close(
                reviews.findById(review).orElseThrow(),
                ReviewStatus.PARTIAL,
                ReviewStopReason.EXECUTION_INCOMPLETE,
                Instant.now()));
        assertThat(count("review_practice", "status = 'WITHHELD' AND reason = 'VERSION_UNAVAILABLE'", review))
                .isOne();
    }

    @Test
    void shouldCompareOnlyWithTheVersionThatTheEarlierReviewReadAndOnlyWhileItStands() {
        UUID first = version();
        closed(submitted(first, 30));
        UUID second = version();
        closed(submitted(second, 20));
        // A review that is still open is no baseline.
        submitted(version(), 15);
        UUID later = submitted(version(), 10).review().getId();

        assertThat(admits(later, second.toString())).isTrue();
        assertThat(admits(later, first.toString()))
                .as("an older version never takes the place of the baseline")
                .isFalse();

        end(second);

        assertThat(admits(later, second.toString())).isFalse();
        assertThat(admits(later, first.toString())).isFalse();
        assertThat(admits(
                        admissions
                                .pending(course, Instant.now(), developer)
                                .review()
                                .getId(),
                        "any"))
                .as("other work has no such rule")
                .isTrue();
    }

    @Test
    void shouldExcludeALaterReviewWithTheSameOrderingTime() {
        UUID earlier = version();
        closed(submitted(earlier, 30));
        Instant orderedAt = Instant.now().minusSeconds(600);
        UUID current = submitted(version(), orderedAt).review().getId();
        UUID later = version();
        closed(submitted(later, orderedAt));

        assertThat(admits(current, later.toString())).isFalse();
        assertThat(admits(current, earlier.toString())).isTrue();
    }

    private void closed(ReviewAdmissionData.Pending pending) {
        jdbc.sql("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = :id")
                .param("id", pending.review().getId())
                .update();
    }

    private boolean admits(UUID review, String priorVersion) {
        return baseline.admits(
                reviews.findByIdAndWorkspaceId(review, workspace).orElseThrow(),
                course.practice().getId(),
                priorVersion);
    }

    private ReviewAdmissionData.Pending submitted(UUID version) {
        return submitted(version, 1);
    }

    private ReviewAdmissionData.Pending submitted(UUID version, int minutesAgo) {
        return submitted(version, Instant.now().minusSeconds(60L * minutesAgo));
    }

    /** A running board review that says it reads {@code version}. */
    private ReviewAdmissionData.Pending submitted(UUID version, Instant orderedAt) {
        var pending = admissions.pending(board, orderedAt, developer, version.toString());
        new BoardReviewRows(jdbc).asBoardReview(pending.review().getId());
        return pending;
    }

    private UUID version() {
        return boards.version(course.workspace(), boardId, developer);
    }

    private void end(UUID version) {
        owner.update("DELETE FROM captured_version WHERE id = ?", version);
    }

    private boolean ended(UUID review) {
        return Boolean.TRUE.equals(transactions.execute(status -> guard.holdsEndedVersion(workspace, review)));
    }

    private long count(String table, String condition, UUID review) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + condition + " AND review_id = :review")
                .param("review", review)
                .query(Long.class)
                .single();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("The latch stayed closed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
