package de.tum.cit.aet.hephaestus.mentor.feedback.response;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

@Entity
@Immutable
@Table(
        name = "feedback_response",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_feedback_response_workspace_id",
                    columnNames = {"id", "workspace_id"})
        },
        indexes = {@Index(name = "idx_feedback_response_latest", columnList = "feedback_id, created_at DESC, id DESC")})
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FeedbackResponse {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "feedback_id", nullable = false, columnDefinition = "UUID")
    private UUID feedbackId;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolution", nullable = true, length = 16)
    private @Nullable FeedbackResolution resolution;

    @Enumerated(EnumType.STRING)
    @Column(name = "usefulness", nullable = true, length = 16)
    private @Nullable FeedbackUsefulness usefulness;

    @Column(name = "comment", nullable = true, columnDefinition = "TEXT")
    private @Nullable String comment;

    @Column(name = "answer_id", columnDefinition = "UUID")
    private @Nullable UUID answerId;

    @Column(name = "answered_at")
    private @Nullable Instant answeredAt;

    @Column(name = "rated_at")
    private @Nullable Instant ratedAt;

    @Column(name = "rating_note", columnDefinition = "TEXT")
    private @Nullable String ratingNote;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public @Nullable String answerNote() {
        return resolution == null ? null : comment;
    }

    /** Earlier rows kept the rating note in comment when there was no answer. */
    public @Nullable String ratingNote() {
        return ratingNote == null && resolution == null ? comment : ratingNote;
    }
}
