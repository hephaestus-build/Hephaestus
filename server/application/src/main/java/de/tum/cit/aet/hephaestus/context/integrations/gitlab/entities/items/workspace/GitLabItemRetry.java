package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** An item number to read again, for as long as this workspace follows the project. */
@Entity
@Table(
        schema = "gitlab",
        name = "item_retry",
        indexes =
                @Index(
                        name = "idx_item_retry_oldest",
                        columnList = "workspace_id, connected_project_id, kind, last_attempt_at, iid"))
@IdClass(GitLabItemRetry.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GitLabItemRetry {
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "connected_project_id", nullable = false)
    private long connectedProjectId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    @Id
    @Column(nullable = false)
    private int iid;

    @Column(name = "last_attempt_at", nullable = false)
    private Instant lastAttemptAt;

    public enum Kind {
        ISSUE,
        MERGE_REQUEST;

        static Kind of(SyncCursorKind list) {
            return list == SyncCursorKind.ISSUE ? ISSUE : MERGE_REQUEST;
        }
    }

    public record Key(long connectedProjectId, Kind kind, int iid) implements Serializable {}
}
