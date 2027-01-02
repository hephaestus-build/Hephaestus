package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.review.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The record of a board's feedback after a review (ADR 0165): which review takes one, that it never changes once it has
 * ended, and when it goes.
 */
class BoardFeedbackRecordIntegrationTest extends AbstractCheckAdmissionIntegrationTest {

    private enum Cause {
        NOT_ADMITTED,
        DEADLINE_PASSED
    }

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private BoardFeedbackPort feedback;

    @Autowired
    private ReviewEnded ended;

    @Autowired
    private BoardReviewRequesters requesters;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    /** The records are workspace rows, which the application's role reads only for a bound workspace. */
    private final JdbcClient owner = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc());

    private Scenario course;
    private long workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
    }

    @Test
    void shouldRecordTheOutcomeOfABoardReviewOnceAndAcceptTheSameCallAgain() {
        UUID delivered = review(true);
        UUID withheld = review(true);
        UUID checks = review(false);

        for (int call = 0; call < 2; call++) {
            record(port -> port.delivered(workspace, delivered));
            record(port -> port.withheld(workspace, withheld, Cause.DEADLINE_PASSED));
            record(port -> port.withheld(workspace, checks, Cause.NOT_ADMITTED));
        }

        assertThat(recorded(delivered)).containsExactly("FEEDBACK:null");
        assertThat(recorded(withheld)).containsExactly("SILENT:DEADLINE_PASSED");
        assertThat(recorded(checks)).containsExactly("SILENT:NOT_ADMITTED");
    }

    @Test
    void shouldRefuseAnotherOutcomeAndKeepTheFirst() {
        UUID review = review(true);
        record(port -> port.withheld(workspace, review, Cause.NOT_ADMITTED));

        assertThatThrownBy(() -> record(port -> port.delivered(workspace, review)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> record(port -> port.withheld(workspace, review, Cause.DEADLINE_PASSED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(recorded(review)).containsExactly("SILENT:NOT_ADMITTED");
    }

    @Test
    void shouldEndAnOpenRecordOnceAndKeepItsEndWhenTheReviewsEndIsToldAgain() {
        UUID review = review(true);
        var end = new ReviewEnded.End(
                workspace,
                review,
                Objects.requireNonNull(course.item().getId()),
                true,
                null,
                ReviewStatus.COMPLETE,
                null,
                true,
                new TreeSet<>(),
                Set.of(),
                false,
                null);

        // In one transaction, so the writer of the feedback finds a record that has ended.
        OrganizationJobs.workspace(workspace)
                .run(() -> transactions.executeWithoutResult(status -> {
                    ended.reviewEnded(end);
                    ended.reviewEnded(end);
                    feedback.withheld(workspace, review, Cause.DEADLINE_PASSED);
                    ended.reviewEnded(end);
                }));

        long board = owner.sql("SELECT item_id FROM review WHERE id=:review")
                .param("review", review)
                .query(Long.class)
                .single();
        assertThat(events.of(SessionWoken.class, SessionWoken::session, "shared:" + board))
                .hasSize(1);
        assertThat(requesters.ofBoard(workspace, board)).containsExactly(review);
        assertThat(requesters.ofBoard(workspace + 1, board))
                .as("another workspace")
                .isEmpty();
        assertThat(recorded(review)).containsExactly("SILENT:DEADLINE_PASSED");
        assertThatThrownBy(() -> record(port -> port.delivered(workspace, review)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldMakeASecondWriterWaitForTheFirstAndThenCompare() throws Exception {
        UUID same = review(true);
        UUID other = review(true);
        var written = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(OrganizationJobs.capture(() -> record(port -> {
                port.delivered(workspace, same);
                port.delivered(workspace, other);
                written.countDown();
                await(commit);
            })));
            try {
                assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
                var repeat = executor.submit(
                        OrganizationJobs.capture(() -> record(port -> port.delivered(workspace, same))));
                var conflict = executor.submit(OrganizationJobs.capture(
                        () -> record(port -> port.withheld(workspace, other, Cause.NOT_ADMITTED))));
                assertThatThrownBy(() -> repeat.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                first.get(10, TimeUnit.SECONDS);
                repeat.get(10, TimeUnit.SECONDS);
                assertThatThrownBy(() -> conflict.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(IllegalStateException.class);
            } finally {
                commit.countDown();
            }
        }

        assertThat(recorded(same)).containsExactly("FEEDBACK:null");
        assertThat(recorded(other)).containsExactly("FEEDBACK:null");
    }

    @Test
    void shouldWriteOnlyWithTheCallersTransaction() {
        UUID review = review(true);

        transactions.executeWithoutResult(status -> {
            feedback.delivered(workspace, review);
            status.setRollbackOnly();
        });
        assertThatThrownBy(() -> feedback.delivered(workspace, review))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(recorded(review)).isEmpty();
    }

    @Test
    void shouldTakeFeedbackOnlyWhenApprovedAndAReasonOnlyForABoardReview() {
        UUID personal = admissions
                .pending(course, Instant.now(), course.account().getId())
                .review()
                .getId();
        fixtureRows
                .sql("UPDATE review SET admitted_at = now() WHERE id = :id")
                .param("id", personal)
                .update();
        for (UUID review : List.of(personal, UUID.randomUUID())) {
            assertThatThrownBy(() -> record(port -> port.withheld(workspace, review, Cause.NOT_ADMITTED)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        UUID other = review(false);
        assertThatThrownBy(() -> record(port -> port.delivered(workspace, other)))
                .isInstanceOf(DataIntegrityViolationException.class);
        record(port -> port.withheld(workspace, other, Cause.NOT_ADMITTED));
        assertThat(recorded(other)).containsExactly("SILENT:NOT_ADMITTED");
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());
        UUID admitted = review(true);
        assertThatThrownBy(() -> record(port -> port.delivered(elsewhere, admitted)))
                .isInstanceOf(DataIntegrityViolationException.class);

        for (UUID review : List.of(personal, admitted))
            assertThat(recorded(review)).isEmpty();
    }

    @Test
    void shouldRefuseARecordThatSaysMoreThanItsStateAndACode() {
        UUID review = review(true);

        for (String values : List.of(
                "'BOARD', NULL, 'SILENT', 'lower_case'",
                "'BOARD', NULL, 'SILENT', 'A_REASON_THAT_IS_LONGER_THAN_32_X'",
                "'BOARD', NULL, 'SILENT', 'TWO WORDS'",
                "'BOARD', NULL, 'SILENT', NULL",
                "'BOARD', NULL, 'FEEDBACK', 'NOT_ADMITTED'",
                "'BOARD', NULL, 'OPEN', 'NOT_ADMITTED'",
                "'BOARD', NULL, 'PENDING', NULL",
                "'BOARD', " + course.account().getId() + ", 'FEEDBACK', NULL",
                "'WORK', " + course.account().getId() + ", 'FEEDBACK', NULL",
                "'PERSON', NULL, 'FEEDBACK', NULL",
                "'STAFF', NULL, 'FEEDBACK', NULL")) {
            assertThatThrownBy(() -> owner.sql("INSERT INTO review_feedback"
                                    + "(id, review_id, workspace_id, audience, account_id, state, reason)"
                                    + " VALUES (gen_random_uuid(), :review, :ws, " + values + ")")
                            .param("review", review)
                            .param("ws", workspace)
                            .update())
                    .as(values)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void shouldNeverChangeARecordOrDeleteItWhileItsReviewStays() {
        UUID review = review(true);
        record(port -> port.delivered(workspace, review));

        for (String statement : List.of(
                "UPDATE review_feedback SET state = 'SILENT', reason = 'NOT_ADMITTED' WHERE review_id = :review",
                "UPDATE review_feedback SET changed_at = now() WHERE review_id = :review",
                "DELETE FROM review_feedback WHERE review_id = :review")) {
            assertThatThrownBy(
                            () -> owner.sql(statement).param("review", review).update())
                    .as(statement)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        assertThat(recorded(review)).containsExactly("FEEDBACK:null");
    }

    @Test
    void shouldGoOnlyWithItsReviewAndItsWorkspace() {
        UUID deleted = review(true);
        UUID purged = review(true);
        record(port -> {
            port.delivered(workspace, deleted);
            port.delivered(workspace, purged);
        });

        fixtureRows
                .sql("DELETE FROM review_item WHERE review_id = :id")
                .param("id", deleted)
                .update();
        fixtureRows
                .sql("DELETE FROM review WHERE id = :id")
                .param("id", deleted)
                .update();

        assertThat(recorded(deleted)).isEmpty();
        assertThat(recorded(purged)).hasSize(1);

        purgeIdle(lifecycle, course.workspace().getWorkspaceSlug());

        assertThat(recorded(purged)).isEmpty();
    }

    /** A running board review whose feedback is approved or not. */
    private UUID review(boolean approved) {
        UUID review = admissions
                .pending(course, Instant.now(), course.account().getId())
                .review()
                .getId();
        new BoardReviewRows(jdbc).asBoardReview(review);
        fixtureRows
                .sql("UPDATE review SET admitted_at = CASE WHEN :approved THEN now() END WHERE id = :id")
                .param("approved", approved)
                .param("id", review)
                .update();
        return review;
    }

    private void record(Consumer<BoardFeedbackPort> write) {
        transactions.executeWithoutResult(status -> write.accept(feedback));
    }

    private List<String> recorded(UUID review) {
        return owner.sql("SELECT state || ':' || coalesce(reason, 'null') FROM review_feedback WHERE review_id = :id")
                .param("id", review)
                .query((row, number) -> Objects.requireNonNull(row.getString(1)))
                .list();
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
