package de.tum.cit.aet.hephaestus.workspaces.project;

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
 * The link through which a signed-in person joins a team project by their own act. A team has at most one. It stops
 * working at {@code expiresAt}, which the database sets. It names no person. Staff revoke it, a team's removal deletes
 * it, and a recovery start deletes every link, so a restore cannot bring back one that staff revoked.
 */
@Entity
@Table(
        name = "project_team_join_link",
        uniqueConstraints = @UniqueConstraint(name = "uk_project_team_join_link_token", columnNames = "token"),
        indexes = @Index(name = "idx_project_team_join_link_team", columnList = "team_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProjectTeamJoinLink {

    @Id
    @Column(name = "team_id", nullable = false, columnDefinition = "UUID")
    private UUID teamId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "token", nullable = false, length = 43)
    private String token;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
