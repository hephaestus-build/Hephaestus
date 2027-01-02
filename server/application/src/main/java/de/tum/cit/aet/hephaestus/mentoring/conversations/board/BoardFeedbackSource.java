package de.tum.cit.aet.hephaestus.mentoring.conversations.board;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * One version of a Finding, or of the board, that board feedback rests on. The row goes with what it names, and the feedback then goes
 * with the row, so no text outlives what it was written from.
 */
@Entity
@Table(
        name = "board_feedback_source",
        indexes = {
            @Index(name = "idx_board_feedback_source_feedback", columnList = "feedback_id, workspace_id"),
            @Index(name = "idx_board_feedback_source_finding", columnList = "finding_version_id, workspace_id"),
            @Index(name = "idx_board_feedback_source_board", columnList = "board_version_id, workspace_id")
        })
@IdClass(BoardFeedbackSource.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class BoardFeedbackSource {
    @Id
    @Column(name = "feedback_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID feedbackId;

    @Id
    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "finding_version_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID findingVersionId;

    @Column(name = "board_version_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID boardVersionId;

    /** Whether the feedback cites the Finding, or only rests on the row. */
    @Column(name = "cited", nullable = false, updatable = false)
    private boolean cited;

    BoardFeedbackSource(UUID feedbackId, int ordinal, long workspaceId, BoardPost.Source source) {
        this.feedbackId = feedbackId;
        this.ordinal = ordinal;
        this.workspaceId = workspaceId;
        this.findingVersionId = source.kind() == BoardPost.Kind.FINDING ? source.id() : null;
        this.boardVersionId = source.kind() == BoardPost.Kind.BOARD_VERSION ? source.id() : null;
        this.cited = source.cited();
    }

    record Key(UUID feedbackId, int ordinal) implements Serializable {}
}
