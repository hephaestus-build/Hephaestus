package de.tum.cit.aet.hephaestus.mentor.feedback;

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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * What Hephaestus said after a review, one row for each audience: feedback is still to come, feedback was stored, or
 * the reason for silence. It holds no text and names none: the texts are the review's {@link Feedback} rows for the same
 * audience, and for a team the post in the review's discussion.
 *
 * <p>No row means that the review has not ended, that it ended before this record existed, or that it was a trial or a
 * repository review. A person also has none after an erasure or retention, or when the review never took them up.
 */
@Entity
@Table(
        name = "review_feedback",
        // The database counts two rows without an account as the same (NULLS NOT DISTINCT).
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_feedback_audience",
                    columnNames = {"review_id", "audience", "account_id"}),
            @UniqueConstraint(
                    name = "uk_review_feedback_id_workspace",
                    columnNames = {"id", "workspace_id"})
        },
        indexes = {
            @Index(name = "idx_review_feedback_review", columnList = "review_id, workspace_id"),
            @Index(name = "idx_review_feedback_account", columnList = "account_id"),
            @Index(name = "idx_review_feedback_changed", columnList = "workspace_id, changed_at")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ReviewFeedback {
    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "review_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID reviewId;

    @Enumerated(EnumType.STRING)
    @Column(name = "audience", nullable = false, updatable = false, length = 16)
    private ReviewFeedbackAudience audience;

    /** The person, on a person's row only. A team's row names no team: the review holds it. */
    @Column(name = "account_id", updatable = false)
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, updatable = false, length = 16)
    private ReviewFeedbackState state;

    /**
     * Why nothing was written: a {@link de.tum.cit.aet.hephaestus.mentor.spi.SilenceReason}, or on a team's row a code
     * for operators that no member sees.
     */
    @Column(name = "reason", updatable = false, length = 32)
    private @Nullable String reason;

    @Column(name = "changed_at", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("clock_timestamp()")
    private Instant changedAt;
}
