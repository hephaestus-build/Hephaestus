package de.tum.cit.aet.hephaestus.mentor.conversation;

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

/**
 * The discussion of one team review, in the team place of a project team (ADR 0165). It names no person. The database
 * admits it only for a review whose audience is this team, and it goes with its team or its review.
 */
@Entity
@Table(
        name = "team_thread",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_team_thread_team",
                    columnNames = {"id", "team_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_team_thread_review",
                    columnNames = {"review_id"})
        },
        indexes = {
            @Index(name = "idx_team_thread_team", columnList = "workspace_id, team_id"),
            @Index(name = "idx_team_thread_review", columnList = "review_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamThread {

    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "team_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private TeamThreadKind kind;

    @Column(name = "review_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID reviewId;

    /** The highest position given to a message of this thread. It only rises. */
    @ColumnDefault("0")
    @Column(name = "last_seq", nullable = false)
    private long lastSeq;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
