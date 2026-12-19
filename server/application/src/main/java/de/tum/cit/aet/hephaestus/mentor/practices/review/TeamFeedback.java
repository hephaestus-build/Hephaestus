package de.tum.cit.aet.hephaestus.mentor.practices.review;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * How the team feedback of one team review ended (ADR 0165). The review holds its team, its version and its producer.
 * The record holds no content and no person, and the database lets nothing change it.
 */
@Entity
@Table(
        name = "team_feedback",
        indexes = @Index(name = "idx_team_feedback_review", columnList = "review_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamFeedback {

    @Id
    @Column(name = "review_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID reviewId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, updatable = false, length = 16)
    private TeamFeedbackState state;

    /** Why the team got no feedback. A code for operators; no team member sees it. */
    @Column(name = "stop_reason", updatable = false, length = 32)
    private @Nullable String stopReason;

    @Column(name = "recorded_at", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("clock_timestamp()")
    private Instant recordedAt;
}
