package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.CheckRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A mentor request answers a sealed review: it names its event and review instead of a source and route, records each
 * outcome as a code, and goes with its review. Only a board's review has no requester.
 */
class MentorReviewShapeIntegrationTest extends BaseIntegrationTest {
    private static final String DIGEST = "a".repeat(64);

    @Autowired
    private WorkspaceRepository workspaces;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Test
    void shouldNameTheRequestOfASealedReviewExactlyWhenTheEventOpenedIt() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID pending = event(workspace, review, board, "PENDING", null);
        UUID request = reviewRequest(workspace, review, pending, board);

        refused(() -> event(workspace, review(workspace), board, "OPENED", null), "ck_mentor_event_kind_shape");
        refused(() -> event(workspace, review(workspace), board, "PENDING", request), "ck_mentor_event_kind_shape");
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, pending);
        assertThat(owner.queryForObject("SELECT request_id FROM mentor_event WHERE id = ?", UUID.class, pending))
                .isEqualTo(request);
    }

    @Test
    void shouldRefuseTheRetiredEventReason() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID recorded = event(workspace, review(workspace), board, "RECORDED", null);
        owner.update("UPDATE mentor_event SET reason = 'BOARD_GONE' WHERE id = ?", recorded);
        refused(
                () -> owner.update("UPDATE mentor_event SET reason = 'AUTHOR_MISMATCH' WHERE id = ?", recorded),
                "ck_mentor_event_reason");
    }

    @ParameterizedTest
    @ValueSource(strings = {"work_outcome", "advice_outcome", "contact_outcome", "post_outcome"})
    void shouldRecordEachOutcomeAsOneOfItsCodes(String column) {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID request = reviewRequest(workspace, review, event(workspace, review, board, "PENDING", null), board);

        for (ReviewOutcome outcome : ReviewOutcome.values()) {
            owner.update("UPDATE mentor_request SET " + column + " = ? WHERE id = ?", outcome.name(), request);
        }
        refused(
                () -> owner.update("UPDATE mentor_request SET " + column + " = 'SAID' WHERE id = ?", request),
                "ck_mentor_request_" + column);
    }

    @Test
    void shouldRefuseTheRetiredRequestEndReason() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID request = reviewRequest(workspace, review, event(workspace, review, board, "PENDING", null), board);
        owner.update("UPDATE mentor_request SET state = 'ANSWERED', end_reason = 'REVIEWED' WHERE id = ?", request);
        refused(
                () -> owner.update("UPDATE mentor_request SET end_reason = 'ALREADY_ANSWERED' WHERE id = ?", request),
                "ck_mentor_request_end_reason");
    }

    @Test
    void shouldRefuseTheRetiredAttemptEndReason() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID request = reviewRequest(workspace, review, event(workspace, review, board, "PENDING", null), board);
        UUID attempt = attempt(request, board, workspace, 1);
        owner.update(
                "UPDATE mentor_attempt SET state = 'ENDED', ended_at = now(), end_reason = 'ANSWERED' WHERE id = ?",
                attempt);
        refused(
                () -> owner.update("UPDATE mentor_attempt SET end_reason = 'CONTINUED' WHERE id = ?", attempt),
                "ck_mentor_attempt_end_reason");
    }

    /** The refusing step is one of its codes, and only a work outcome of CHECK_REFUSED carries one. */
    @Test
    void shouldStoreTheRefusingStepOnlyBesideACheckRefusedWork() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID request = reviewRequest(workspace, review, event(workspace, review, board, "PENDING", null), board);

        for (CheckRefusal step : CheckRefusal.values()) {
            owner.update(
                    "UPDATE mentor_request SET work_outcome = 'CHECK_REFUSED', work_refusal = ? WHERE id = ?",
                    step.name(),
                    request);
        }
        refused(
                () -> owner.update("UPDATE mentor_request SET work_refusal = 'SAID' WHERE id = ?", request),
                "ck_mentor_request_work_refusal");
        refused(
                () -> owner.update("UPDATE mentor_request SET work_outcome = 'SUBMITTED' WHERE id = ?", request),
                "ck_mentor_request_work_refusal_outcome");
        refused(
                () -> owner.update("UPDATE mentor_request SET work_outcome = NULL WHERE id = ?", request),
                "ck_mentor_request_work_refusal_outcome");
    }

    @Test
    void shouldOpenOneRequestPerReviewAndPerEvent() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID event = event(workspace, review, board, "PENDING", null);
        reviewRequest(workspace, review, event, board);

        refused(() -> reviewRequest(workspace, review(workspace), event, board), "uk_mentor_request_event");
        refused(() -> reviewRequest(workspace, review, UUID.randomUUID(), board), "uk_mentor_request_review");
        refused(() -> reviewRequest(workspace(), review, UUID.randomUUID(), board), "sfk_mentor_request_review");
    }

    /**
     * A review's purge or retention removes the request and its attempts for either owner. The event that opened the
     * request names it, and goes in the same delete.
     */
    @Test
    void shouldEraseAReviewsRequestWithTheReview() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID kept = review(workspace);
        UUID opened = event(workspace, review, board, "PENDING", null);
        UUID request = reviewRequest(workspace, review, opened, board);
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, opened);
        UUID keptRequest = reviewRequest(workspace, kept, event(workspace, kept, board, "PENDING", null), board);
        UUID attempt = attempt(request, board, workspace, 1);

        owner.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("mentor_request", request)).isZero();
        assertThat(count("mentor_event", opened)).isZero();
        assertThat(count("mentor_attempt", attempt)).isZero();
        assertThat(count("mentor_request", keptRequest)).isOne();
    }

    private void refused(Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("refused through %s", constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    private UUID event(long workspace, UUID review, long board, String disposition, @Nullable UUID request) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, kind, disposition, request_id, workspace_id, review_id,
                    job_id, admission_digest, occurred_at, received_at, board_id)
                VALUES (?, 'REVIEW_SEALED', ?, ?, ?, ?, ?, ?, now(), now(), ?)
                """, event, disposition, request, workspace, review, UUID.randomUUID(), DIGEST, board);
        return event;
    }

    private UUID reviewRequest(long workspace, UUID review, UUID event, long board) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, board_id)
                VALUES (?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', ?)
                """, request, event, review, workspace, board);
        return request;
    }

    private UUID attempt(UUID request, long board, @Nullable Long workspace, int version) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, board_id, workspace_id)
                VALUES (?, ?, ?, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), ?, ?)
                """, attempt, request, version, board, workspace);
        return attempt;
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind, audience)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, item, workspace);
        return review;
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-review-" + UUID.randomUUID()))
                .getId());
    }

    private int count(String table, UUID id) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id));
    }
}
