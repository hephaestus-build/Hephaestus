package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Board reviews and feedback rows. The seeders of these tests create a review for a person, and a review keeps the
 * audience it was created with, so a test rewrites the seeded row into the one a board review has.
 */
public final class BoardReviewRows {
    private final JdbcClient jdbc;

    public BoardReviewRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Turns the workspace's board reviews on or off, as an admin does, with a default that lets practices give feedback
     * on the work: a practice whose feedback is private does not review a board.
     */
    public void takesBoardReviews(long workspaceId, boolean on) {
        PracticeSettingsFixtures.automaticWithWorkCopy(workspaceId);
        jdbc.sql("UPDATE workspace SET board_reviews_enabled = :on WHERE id = :ws")
                .param("on", on)
                .param("ws", workspaceId)
                .update();
    }

    /** Gives {@code review} the audience and the version kind of a board review. */
    public void asBoardReview(UUID review) {
        audience(review, ReviewAudience.BOARD);
    }

    /** Gives {@code review} an audience, with the kind of version that goes with it. */
    public void audience(UUID review, ReviewAudience audience) {
        audience(review, audience == ReviewAudience.BOARD ? "SUBMITTED_VERSION" : "ITEM_REVISION", audience);
    }

    /**
     * Gives {@code review} an audience and a kind of version. The audience guard is a trigger, so the rewrite turns
     * triggers off for its own statement only; the checks on the row still hold. Feedback written earlier keeps its old
     * audience, so give the review its audience first.
     */
    public void audience(UUID review, String versionKind, ReviewAudience audience) {
        // The driver sends the three statements as one implicit transaction outside a test's transaction; inside one,
        // the last statement turns the triggers back on.
        jdbc.sql("SET LOCAL session_replication_role = replica;"
                        + " UPDATE review SET version_kind = :kind, audience = :audience WHERE id = :id;"
                        + " SET LOCAL session_replication_role = origin")
                .param("kind", versionKind)
                .param("audience", audience.name())
                .param("id", review)
                .update();
    }

    /** The written feedback of a board review on the board, resting on and citing {@code checks}. */
    public UUID boardFeedback(long workspaceId, long boardId, UUID review, String body, UUID... checks) {
        UUID id = UUID.randomUUID();
        var owner = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc());
        owner.sql("INSERT INTO board_feedback(id, workspace_id, board_id, review_id, request_id, body, created_at)"
                        + " VALUES (:id, :ws, :board, :review, gen_random_uuid(), :body, now())")
                .param("id", id)
                .param("ws", workspaceId)
                .param("board", boardId)
                .param("review", review)
                .param("body", body)
                .update();
        for (int ordinal = 0; ordinal < checks.length; ordinal++)
            owner.sql("INSERT INTO board_feedback_source(feedback_id, ordinal, workspace_id, check_id, cited)"
                            + " VALUES (:id, :ordinal, :ws, :check, true)")
                    .param("id", id)
                    .param("ordinal", ordinal)
                    .param("ws", workspaceId)
                    .param("check", checks[ordinal])
                    .update();
        return id;
    }

    /**
     * Feedback of {@code review} to the developer of {@code basis}, which rests on it. A delivered row was delivered when
     * the check was recorded; a withheld one needs {@code stopReason}.
     */
    public UUID feedback(
            UUID review,
            ReviewCheck basis,
            String destination,
            String state,
            @Nullable String stopReason,
            boolean delivered) {
        return feedbackAt(review, basis, destination, state, stopReason, delivered, basis.getRecordedAt());
    }

    UUID feedbackAt(
            UUID review,
            ReviewCheck basis,
            String destination,
            String state,
            @Nullable String stopReason,
            boolean delivered,
            Instant createdAt) {
        UUID id = feedbackRow(review, basis, destination, state, stopReason, delivered, createdAt);
        basis(id, basis);
        return id;
    }

    private UUID feedbackRow(
            UUID review,
            ReviewCheck basis,
            String destination,
            String state,
            @Nullable String stopReason,
            boolean delivered,
            Instant createdAt) {
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(createdAt);
        jdbc.sql(
                        "INSERT INTO feedback(id, workspace_id, review_id, item_id,item_kind, person_account_id, destination, state,"
                                + " stop_reason, body, checks, created_at, delivered_at) VALUES (:id, :ws, :review, :item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),"
                                + " :developer, :destination, :state, :reason, 'Recorded feedback', '{}'::jsonb, :at, :delivered)")
                .param("id", id)
                .param("ws", basis.getWorkspaceId())
                .param("review", review)
                .param("item", basis.getItemId())
                .param("developer", Objects.requireNonNull(basis.getAboutAccountId()))
                .param("destination", destination)
                .param("state", state)
                .param("reason", stopReason)
                .param("at", at)
                .param("delivered", delivered ? at : null)
                .update();
        return id;
    }

    private void basis(UUID feedback, ReviewCheck basis) {
        jdbc.sql("INSERT INTO text_source(id, workspace_id, feedback_id, check_id, person_account_id, ordinal,"
                        + " practice_id, review_id, review_audience)"
                        + " SELECT :id, :ws, :feedback, r.id, :developer, 0, r.practice_id, r.review_id, v.audience"
                        + " FROM review_check r JOIN review v ON v.id = r.review_id WHERE r.id = :check")
                .param("id", UUID.randomUUID())
                .param("ws", basis.getWorkspaceId())
                .param("feedback", feedback)
                .param("check", basis.getId())
                .param("developer", Objects.requireNonNull(basis.getAboutAccountId()))
                .update();
    }

    /** A summary copy of {@code feedback} that the provider confirmed. */
    public void postedCopy(ReviewCheck basis, UUID feedback) {
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,write_key,write_marker,external_ref,external_url,created_at,posted_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'SUMMARY',0,'POSTED',CAST(:at AS timestamptz),:key,:marker,:ref,:url,CAST(:at AS timestamptz),CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", id)
                .param("ws", basis.getWorkspaceId())
                .param("feedback", feedback)
                .param("at", at)
                .param("key", id.toString())
                .param("marker", FeedbackTestMarkers.copyMarker(id))
                .param("ref", "comment-" + id)
                .param("url", "https://example.test/comment/" + id)
                .update();
    }
}
