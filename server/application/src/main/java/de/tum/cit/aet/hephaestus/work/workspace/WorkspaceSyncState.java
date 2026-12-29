package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Which repositories a workspace follows, and when a sync last read what belongs to its whole source account. A
 * workspace without a row chose nothing and never synced. {@link StoredWorkspaceSyncStates} is the only reader and
 * writer.
 */
@Entity
@Table(name = "workspace_sync_state")
@Getter
@NoArgsConstructor
class WorkspaceSyncState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private @Nullable Long connectionId;

    @Column(unique = true)
    private @Nullable Long organizationId;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    /** Which projects a GitLab workspace follows. Null counts as all of them. */
    @Enumerated(EnumType.STRING)
    @Column(name = "repository_selection", length = 16)
    private @Nullable RepositorySelection repositorySelection;

    @Column(name = "teams_synced_at")
    private @Nullable Instant teamsSyncedAt;

    @Column(name = "sub_issues_synced_at")
    private @Nullable Instant subIssuesSyncedAt;

    @Column(name = "issue_types_synced_at")
    private @Nullable Instant issueTypesSyncedAt;

    @Column(name = "issue_dependencies_synced_at")
    private @Nullable Instant issueDependenciesSyncedAt;
}
