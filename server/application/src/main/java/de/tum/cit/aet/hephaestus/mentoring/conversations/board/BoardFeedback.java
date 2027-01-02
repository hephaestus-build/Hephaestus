package de.tum.cit.aet.hephaestus.mentoring.conversations.board;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * What Hephaestus wrote from one board review. A row never changes: the database deletes it when a row that it rests on
 * goes ({@link BoardFeedbackSource}).
 */
@Entity
@Table(
        name = "board_feedback",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_board_feedback_review",
                    columnNames = {"review_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_board_feedback_workspace",
                    columnNames = {"id", "workspace_id"})
        },
        indexes = @Index(name = "idx_board_feedback_board", columnList = "board_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class BoardFeedback {
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "board_id", nullable = false, updatable = false)
    private long boardId;

    @Column(name = "review_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID reviewId;

    /** Names the run that wrote it, or the request of the earlier engine. It has no key, because neither is kept as long. */
    @Column(name = "request_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID requestId;

    @Column(name = "body", nullable = false, updatable = false, columnDefinition = "TEXT")
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    BoardFeedback(UUID id, BoardPost post, Instant createdAt) {
        this.id = id;
        this.workspaceId = post.workspaceId();
        this.boardId = post.boardId();
        this.reviewId = post.reviewId();
        this.requestId = post.requestId();
        this.body = post.body();
        this.createdAt = createdAt;
    }
}
