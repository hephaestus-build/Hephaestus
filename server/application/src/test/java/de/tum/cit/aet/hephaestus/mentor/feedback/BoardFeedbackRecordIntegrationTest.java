package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.together.SessionWoken;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.Arrays;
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
import org.jspecify.annotations.Nullable;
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
class BoardFeedbackRecordIntegrationTest extends AbstractResultAdmissionIntegrationTest {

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
    private JdbcClient jdbc;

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
        UUID delivered = review("BOARD");
        UUID withheld = review("BOARD");
        UUID observations = review("OBSERVATIONS");

        for (int call = 0; call < 2; call++) {
            record(port -> port.delivered(workspace, delivered));
            record(port -> port.withheld(workspace, withheld, Cause.DEADLINE_PASSED));
            record(port -> port.withheld(workspace, observations, Cause.NOT_ADMITTED));
        }

        assertThat(recorded(delivered)).containsExactly("FEEDBACK:null");
        assertThat(recorded(withheld)).containsExactly("SILENT:DEADLINE_PASSED");
        assertThat(recorded(observations)).containsExactly("SILENT:NOT_ADMITTED");
    }

    @Test
    void shouldRefuseAnotherOutcomeAndKeepTheFirst() {
        UUID review = review("BOARD");
        record(port -> port.withheld(workspace, review, Cause.NOT_ADMITTED));

        assertThatThrownBy(() -> record(port -> port.delivered(workspace, review)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> record(port -> port.withheld(workspace, review, Cause.DEADLINE_PASSED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(recorded(review)).containsExactly("SILENT:NOT_ADMITTED");
    }

    @Test
    void shouldEndAnOpenRecordOnceAndKeepItsEndWhenTheReviewsEndIsToldAgain() {
        UUID review = review("BOARD");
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
        transactions.executeWithoutResult(status -> {
            ended.reviewEnded(end);
            ended.reviewEnded(end);
            feedback.withheld(workspace, review, Cause.DEADLINE_PASSED);
            ended.reviewEnded(end);
        });

        long board = owner.sql("SELECT item_id FROM review WHERE id=:review")
                .param("review", review)
                .query(Long.class)
                .single();
        assertThat(events.of(SessionWoken.class, SessionWoken::session, "work:" + board))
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
        UUID same = review("BOARD");
        UUID other = review("BOARD");
        var written = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> record(port -> {
                port.delivered(workspace, same);
                port.delivered(workspace, other);
                written.countDown();
                await(commit);
            }));
            try {
                assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();
                var repeat = executor.submit(() -> record(port -> port.delivered(workspace, same)));
                var conflict =
                        executor.submit(() -> record(port -> port.withheld(workspace, other, Cause.NOT_ADMITTED)));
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
        UUID review = review("BOARD");

        transactions.executeWithoutResult(status -> {
            feedback.delivered(workspace, review);
            status.setRollbackOnly();
        });
        assertThatThrownBy(() -> feedback.delivered(workspace, review))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(recorded(review)).isEmpty();
    }

    @Test
    void shouldTakeFeedbackOnlyFromTheBoardProducerAndAReasonOnlyForABoardReview() {
        UUID personal = admissions
                .pending(course, Instant.now(), course.account().getId())
                .review()
                .getId();
        jdbc.sql("UPDATE review SET feedback_producer = 'BOARD' WHERE id = :id")
                .param("id", personal)
                .update();
        for (UUID review : List.of(personal, UUID.randomUUID())) {
            assertThatThrownBy(() -> record(port -> port.withheld(workspace, review, Cause.NOT_ADMITTED)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        for (@Nullable String producer : Arrays.asList("OBSERVATIONS", "LEGACY", "MENTOR", "WORK_PLACE", null)) {
            UUID other = review(producer);
            assertThatThrownBy(() -> record(port -> port.delivered(workspace, other)))
                    .as("feedback from %s", producer)
                    .isInstanceOf(DataIntegrityViolationException.class);
            record(port -> port.withheld(workspace, other, Cause.NOT_ADMITTED));
            assertThat(recorded(other)).as("%s", producer).containsExactly("SILENT:NOT_ADMITTED");
        }
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());
        UUID admitted = review("BOARD");
        assertThatThrownBy(() -> record(port -> port.delivered(elsewhere, admitted)))
                .isInstanceOf(DataIntegrityViolationException.class);

        for (UUID review : List.of(personal, admitted))
            assertThat(recorded(review)).isEmpty();
    }

    @Test
    void shouldRefuseARecordThatSaysMoreThanItsStateAndACode() {
        UUID review = review("BOARD");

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
        UUID review = review("BOARD");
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
        UUID deleted = review("BOARD");
        UUID purged = review("BOARD");
        record(port -> {
            port.delivered(workspace, deleted);
            port.delivered(workspace, purged);
        });

        jdbc.sql("DELETE FROM review_item WHERE review_id = :id")
                .param("id", deleted)
                .update();
        jdbc.sql("DELETE FROM review_job WHERE review_id = :id")
                .param("id", deleted)
                .update();
        jdbc.sql("DELETE FROM review WHERE id = :id").param("id", deleted).update();

        assertThat(recorded(deleted)).isEmpty();
        assertThat(recorded(purged)).hasSize(1);

        // A workspace with open work refuses the purge.
        jdbc.sql("DELETE FROM review_job WHERE workspace_id = :ws")
                .param("ws", workspace)
                .update();
        lifecycle.purgeWorkspace(course.workspace().getWorkspaceSlug());

        assertThat(recorded(purged)).isEmpty();
    }

    /** A running board review whose seal pinned {@code producer}. */
    private UUID review(@Nullable String producer) {
        UUID review = admissions
                .pending(course, Instant.now(), course.account().getId())
                .review()
                .getId();
        new BoardReviewRows(jdbc).asBoardReview(review);
        jdbc.sql("UPDATE review SET feedback_producer = CAST(:producer AS varchar) WHERE id = :id")
                .param("producer", producer)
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
