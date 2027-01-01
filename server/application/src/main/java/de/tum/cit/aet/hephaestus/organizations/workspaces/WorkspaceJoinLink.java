package de.tum.cit.aet.hephaestus.organizations.workspaces;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(
        name = "workspace_join_link",
        uniqueConstraints = @UniqueConstraint(name = "uk_workspace_join_link_token", columnNames = "token"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WorkspaceJoinLink {
    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "token", nullable = false, length = 43)
    private String token;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}
