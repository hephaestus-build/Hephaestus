package de.tum.cit.aet.hephaestus.workspaces.project;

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

/**
 * One record of what a team decided about a problem of its submitted work, in the team's own words (ADR 0165). Records
 * are append-only: a new record supersedes the latest one of its chain, and {@code rootId} names the chain. The version
 * and the practice are plain ids, because the project module depends on neither; the database checks both at insert,
 * so a record stays when its version ends or its practice goes. An erasure keeps the record and drops its author.
 */
@Entity
@Table(
        name = "team_decision",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_team_decision_team",
                    columnNames = {"id", "team_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_team_decision_supersedes",
                    columnNames = {"supersedes_id"})
        },
        indexes = {
            @Index(name = "idx_team_decision_team", columnList = "workspace_id, team_id"),
            @Index(name = "idx_team_decision_version", columnList = "version_id"),
            @Index(name = "idx_team_decision_author", columnList = "decided_by"),
            @Index(name = "idx_team_decision_root", columnList = "root_id"),
            @Index(name = "idx_team_decision_supersedes", columnList = "supersedes_id, team_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamDecision {

    static final int MAX_PROBLEM_IDENTITY_LENGTH = 512;
    public static final int MAX_NOTE_LENGTH = 2000;

    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "team_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Column(name = "root_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID rootId;

    @Column(name = "supersedes_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID supersedesId;

    @Column(name = "version_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID versionId;

    @Column(name = "practice_id", nullable = false, updatable = false)
    private long practiceId;

    @Column(name = "problem_identity", nullable = false, updatable = false, length = MAX_PROBLEM_IDENTITY_LENGTH)
    private String problemIdentity;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, updatable = false, length = 16)
    private TeamDecisionState state;

    @Column(name = "note", updatable = false, length = MAX_NOTE_LENGTH)
    private @Nullable String note;

    /** Required at insert; an erasure of the author sets it to NULL and keeps the record. */
    @Column(name = "decided_by")
    private @Nullable Long decidedBy;

    @Column(name = "decided_at", nullable = false, updatable = false)
    private Instant decidedAt;
}
