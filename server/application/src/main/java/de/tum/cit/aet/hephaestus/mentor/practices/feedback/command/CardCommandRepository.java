package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CardCommandRepository extends JpaRepository<CardCommand, UUID> {

    /** The open command on a copy; at most one exists ({@code uk_card_command_pending}). */
    @Query(value = """
        SELECT * FROM card_command WHERE workspace_id = :workspaceId AND copy_feedback_id = :copyFeedbackId
          AND state = 'PENDING'
        """, nativeQuery = true)
    Optional<CardCommand> findPending(
            @Param("workspaceId") long workspaceId, @Param("copyFeedbackId") UUID copyFeedbackId);

    /**
     * The newest command on each of these copies, which keeps a card that the page holds only for its copy while the
     * page shows why the command was refused.
     */
    @Query(
            value = """
        SELECT DISTINCT ON (c.copy_feedback_id) c.* FROM card_command c
        JOIN feedback f ON f.workspace_id = c.workspace_id AND f.id = c.copy_feedback_id
        WHERE c.workspace_id = :workspaceId AND c.copy_feedback_id IN (:copyFeedbackIds) AND\s""" + TeamAudience.FEEDBACK
                    + " ORDER BY c.copy_feedback_id, c.confirmed_at DESC, c.operation_id DESC",
            nativeQuery = true)
    List<CardCommand> findNewest(
            @Param("workspaceId") long workspaceId, @Param("copyFeedbackIds") Collection<UUID> copyFeedbackIds);

    /**
     * Stores an open command, unless its {@code operationId} is stored already. A request on another copy takes another
     * feedback lock, so it can store the same ID first: this insert then waits for it and stores nothing.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
        INSERT INTO card_command (operation_id, workspace_id, feedback_id, copy_feedback_id, command, state, confirmed_at)
        VALUES (:operationId, :workspaceId, :feedbackId, :copyFeedbackId, :command, 'PENDING', :confirmedAt)
        ON CONFLICT (operation_id) DO NOTHING
        """, nativeQuery = true)
    int insertPending(
            @Param("operationId") UUID operationId,
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyFeedbackId") UUID copyFeedbackId,
            @Param("command") String command,
            @Param("confirmedAt") Instant confirmedAt);

    /** Settles an open command; a command settles once. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE card_command SET state = :state, reason = :reason, settled_at = :settledAt
        WHERE workspace_id = :workspaceId AND operation_id = :operationId AND state = 'PENDING'
        """, nativeQuery = true)
    int settle(
            @Param("workspaceId") long workspaceId,
            @Param("operationId") UUID operationId,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("settledAt") Instant settledAt);
}
