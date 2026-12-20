package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A person's confirmed command on the copy on the work. {@code feedbackId} is the practice-page feedback that the person
 * confirmed it on, and {@code copyFeedbackId} the on-work feedback that it acts on. Ids only: the person is the person of
 * the feedback.
 */
@Entity
@Table(name = "card_command")
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CardCommand {

    @Id
    @Column(name = "operation_id", nullable = false, columnDefinition = "UUID")
    private UUID operationId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "feedback_id", nullable = false, columnDefinition = "UUID")
    private UUID feedbackId;

    @Column(name = "copy_feedback_id", nullable = false, columnDefinition = "UUID")
    private UUID copyFeedbackId;

    @Enumerated(EnumType.STRING)
    @Column(name = "command", nullable = false, length = 16)
    private CardCommandKind command;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 8)
    private CardCommandState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = true, length = 16)
    private @Nullable CardCommandRefusal reason;

    @Column(name = "confirmed_at", nullable = false)
    private Instant confirmedAt;

    @Column(name = "settled_at", nullable = true)
    private @Nullable Instant settledAt;
}
