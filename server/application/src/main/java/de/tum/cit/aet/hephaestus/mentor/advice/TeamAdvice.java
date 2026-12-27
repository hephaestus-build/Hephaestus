package de.tum.cit.aet.hephaestus.mentor.advice;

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
import org.jspecify.annotations.Nullable;

/** Historical guidance kept for erasure and for the visibility of earlier team feedback. */
@Entity
@Table(
        name = "team_advice",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_team_advice_practice",
                    columnNames = {"workspace_id", "team_id", "practice_id"}),
            @UniqueConstraint(
                    name = "uk_team_advice_team",
                    columnNames = {"id", "team_id", "workspace_id"})
        },
        indexes = @Index(name = "idx_team_advice_practice", columnList = "practice_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamAdvice {
    enum RetireReason {
        RESOLVED,
        PRACTICE_CHANGED,
        NO_LONGER_APPLIES
    }

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "team_id", nullable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Column(name = "practice_id", nullable = false)
    private long practiceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private AdviceState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "retire_reason", length = 24)
    private @Nullable RetireReason retireReason;

    @Column(name = "retired_at")
    private @Nullable Instant retiredAt;

    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "latest_revision")
    private @Nullable Integer latestRevision;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
