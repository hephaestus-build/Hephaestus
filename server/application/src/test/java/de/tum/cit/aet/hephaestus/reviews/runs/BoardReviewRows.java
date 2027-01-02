package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.UUID;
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

    /** The written feedback of a board review on the board, resting on and citing these versions of Findings. */
    public UUID boardFeedback(long workspaceId, long boardId, UUID review, String body, UUID... findings) {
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
        for (int ordinal = 0; ordinal < findings.length; ordinal++)
            owner.sql("INSERT INTO board_feedback_source(feedback_id, ordinal, workspace_id, finding_version_id, cited)"
                            + " VALUES (:id, :ordinal, :ws, :finding, true)")
                    .param("id", id)
                    .param("ordinal", ordinal)
                    .param("ws", workspaceId)
                    .param("finding", findings[ordinal])
                    .update();
        return id;
    }
}
