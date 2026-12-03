package de.tum.cit.aet.hephaestus.project;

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
import org.jspecify.annotations.Nullable;

/**
 * The link through which a signed-in person joins a team project by their own act. A person who is not a member of the
 * workspace becomes a member in the same act. A team has at most one link. It names no person. It works until it
 * expires or staff revoke it; a team's removal deletes it, and a recovery start deletes every link, so a restore cannot
 * bring back one that staff revoked.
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

    /** When the link stops working; null for a link that works until staff revoke it. */
    @Column(name = "expires_at")
    private @Nullable Instant expiresAt;
}
