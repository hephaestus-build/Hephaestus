package de.tum.cit.aet.hephaestus.mentor.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.practices.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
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
 * The record of how a team review's feedback ended (ADR 0165): which review takes one, that it is written once and never
 * changes, and when it goes.
 */
class TeamFeedbackIntegrationTest extends AbstractResultAdmissionIntegrationTest {

    private enum Cause {
        NOT_ADMITTED,
        DEADLINE_PASSED
    }

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private TeamFeedbackPort feedback;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private Scenario course;
    private long workspace;
    private UUID team;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
        team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, 'Cups', now())")
                .param("id", team)
                .param("ws", workspace)
                .update();
    }

    @Test
    void shouldRecordTheOutcomeOfATeamReviewOnceAndAcceptTheSameCallAgain() {
        UUID delivered = review("TEAM");
        UUID withheld = review("TEAM");
        UUID observations = review("OBSERVATIONS");

        for (int call = 0; call < 2; call++) {
            record(port -> port.delivered(workspace, delivered));
            record(port -> port.withheld(workspace, withheld, Cause.DEADLINE_PASSED));
            record(port -> port.withheld(workspace, observations, Cause.NOT_ADMITTED));
        }

        assertThat(recorded(delivered)).containsExactly("DELIVERED:null");
        assertThat(recorded(withheld)).containsExactly("WITHHELD:DEADLINE_PASSED");
        assertThat(recorded(observations)).containsExactly("WITHHELD:NOT_ADMITTED");
    }

    @Test
    void shouldRefuseAnotherOutcomeAndKeepTheFirst() {
        UUID review = review("TEAM");
        record(port -> port.withheld(workspace, review, Cause.NOT_ADMITTED));

        assertThatThrownBy(() -> record(port -> port.delivered(workspace, review)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> record(port -> port.withheld(workspace, review, Cause.DEADLINE_PASSED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(recorded(review)).containsExactly("WITHHELD:NOT_ADMITTED");
    }

    @Test
    void shouldMakeASecondWriterWaitForTheFirstAndThenCompare() throws Exception {
        UUID same = review("TEAM");
        UUID other = review("TEAM");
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

        assertThat(recorded(same)).containsExactly("DELIVERED:null");
        assertThat(recorded(other)).containsExactly("DELIVERED:null");
    }

    @Test
    void shouldWriteOnlyWithTheCallersTransaction() {
        UUID review = review("TEAM");

        transactions.executeWithoutResult(status -> {
            feedback.delivered(workspace, review);
            status.setRollbackOnly();
        });
        assertThatThrownBy(() -> feedback.delivered(workspace, review))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(recorded(review)).isEmpty();
    }

    @Test
    void shouldRefuseAReviewThatNoTeamProducerTook() {
        UUID personal = admissions
                .pending(course, Instant.now(), course.account().getId())
                .review()
                .getId();
        jdbc.sql("UPDATE review SET feedback_producer = 'TEAM' WHERE id = :id")
                .param("id", personal)
                .update();
        UUID observations = review("OBSERVATIONS");
        List<UUID> refused = List.of(
                personal, review("LEGACY"), review("MENTOR"), review("WORK_PLACE"), review(null), UUID.randomUUID());

        for (UUID review : refused) {
            assertThatThrownBy(() -> record(port -> port.withheld(workspace, review, Cause.NOT_ADMITTED)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> record(port -> port.delivered(workspace, observations)))
                .isInstanceOf(DataIntegrityViolationException.class);
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());
        UUID admitted = review("TEAM");
        assertThatThrownBy(() -> record(port -> port.delivered(elsewhere, admitted)))
                .isInstanceOf(DataIntegrityViolationException.class);

        for (UUID review : List.of(personal, observations, admitted))
            assertThat(recorded(review)).isEmpty();
    }

    @Test
    void shouldRefuseARecordThatSaysMoreThanItsStateAndACode() {
        UUID review = review("TEAM");

        for (String values : List.of(
                "'WITHHELD', 'lower_case'",
                "'WITHHELD', 'A_REASON_THAT_IS_LONGER_THAN_32_X'",
                "'WITHHELD', 'TWO WORDS'",
                "'WITHHELD', NULL",
                "'DELIVERED', 'NOT_ADMITTED'",
                "'PENDING', 'NOT_ADMITTED'")) {
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO team_feedback(review_id, workspace_id, state, stop_reason)"
                                    + " VALUES (:review, :ws, " + values + ")")
                            .param("review", review)
                            .param("ws", workspace)
                            .update())
                    .as(values)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void shouldNeverChangeARecordOrDeleteItWhileItsReviewStays() {
        UUID review = review("TEAM");
        record(port -> port.delivered(workspace, review));

        for (String statement : List.of(
                "UPDATE team_feedback SET state = 'WITHHELD', stop_reason = 'NOT_ADMITTED' WHERE review_id = :review",
                "UPDATE team_feedback SET recorded_at = now() WHERE review_id = :review",
                "DELETE FROM team_feedback WHERE review_id = :review")) {
            assertThatThrownBy(() -> jdbc.sql(statement).param("review", review).update())
                    .as(statement)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        assertThat(recorded(review)).containsExactly("DELIVERED:null");
    }

    @Test
    void shouldAcceptTheOutcomeAfterTheTeamIsRemovedAndTheReviewHasEnded() {
        UUID review = review("TEAM");
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :id")
                .param("id", team)
                .update();
        jdbc.sql("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = :id")
                .param("id", review)
                .update();

        record(port -> port.withheld(workspace, review, Cause.DEADLINE_PASSED));

        assertThat(recorded(review)).containsExactly("WITHHELD:DEADLINE_PASSED");
    }

    @Test
    void shouldGoOnlyWithItsReviewAndItsWorkspace() {
        UUID deleted = review("TEAM");
        UUID purged = review("TEAM");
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

    /** A running review for the team whose seal pinned {@code producer}. */
    private UUID review(@Nullable String producer) {
        UUID review = admissions
                .pending(course, Instant.now(), course.account().getId())
                .review()
                .getId();
        new TeamReviewRows(jdbc).readBy(review, team);
        jdbc.sql("UPDATE review SET feedback_producer = CAST(:producer AS varchar) WHERE id = :id")
                .param("producer", producer)
                .param("id", review)
                .update();
        return review;
    }

    private void record(Consumer<TeamFeedbackPort> write) {
        transactions.executeWithoutResult(status -> write.accept(feedback));
    }

    private List<String> recorded(UUID review) {
        return jdbc.sql("SELECT state || ':' || coalesce(stop_reason, 'null') FROM team_feedback WHERE review_id = :id")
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
