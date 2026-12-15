package de.tum.cit.aet.hephaestus.practices.feedback.command;

import java.time.Instant;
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

    /** The command that a person confirmed on a copy; every card of the copy reads it. */
    Optional<CardCommand> findByOperationIdAndWorkspaceIdAndCopyFeedbackId(
            UUID operationId, long workspaceId, UUID copyFeedbackId);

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
