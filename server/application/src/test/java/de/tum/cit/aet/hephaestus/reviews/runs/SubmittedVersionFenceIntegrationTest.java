package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
class SubmittedVersionFenceIntegrationTest extends AbstractCheckAdmissionIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspace;
    }

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewWriteGuard guard;

    @Autowired
    private ItemRepository items;

    @Autowired
    @FixtureSql.Rows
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
        var item = WorkFixtures.item(items, workspace, boards.item(course.workspace(), boardId))
                .orElseThrow();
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
            var write = executor.submit(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                assertThat(guard.holdsEndedVersion(workspace, review)).isFalse();
                held.countDown();
                await(commit);
            })));
            try {
                assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
                var deletion = executor.submit(OrganizationJobs.capture(() -> end(version)));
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
            var deletion =
                    executor.submit(OrganizationJobs.capture(() -> ownerTransactions.executeWithoutResult(status -> {
                        end(version);
                        deleted.countDown();
                        await(commit);
                    })));
            try {
                assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();
                var write = executor.submit(OrganizationJobs.captureCall(() -> ended(review)));
                assertThatThrownBy(() -> write.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                deletion.get(10, TimeUnit.SECONDS);
                assertThat(write.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                commit.countDown();
            }
        }
    }

    /** A running board review that says it reads {@code version}. */
    private ReviewAdmissionData.Pending submitted(UUID version) {
        var pending = admissions.pending(board, Instant.now().minusSeconds(60), developer, version.toString());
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

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("The latch stayed closed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
