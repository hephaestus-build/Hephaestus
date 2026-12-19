package de.tum.cit.aet.hephaestus.workspaces.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
 * An admin's removal of a person from the workspace, or from one team when {@link #teamId} is set. A join through a
 * link that existed at the removal is refused, so only a link made later lets the person back. A person's own leave
 * writes none. The person's erasure deletes their rows, and the workspace and the team delete theirs.
 */
@Entity
@Table(
        name = "team_join_block",
        indexes = {
            @Index(name = "idx_team_join_block_account", columnList = "account_id, workspace_id"),
            @Index(name = "idx_team_join_block_workspace", columnList = "workspace_id, account_id"),
            @Index(name = "idx_team_join_block_team", columnList = "team_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamJoinBlock {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "team_id")
    private @Nullable UUID teamId;

    @Column(name = "blocked_at", nullable = false, insertable = false, updatable = false)
    @ColumnDefault("clock_timestamp()")
    private Instant blockedAt;
}
