package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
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
        name = "gitlab_item_retry",
        indexes =
                @Index(
                        name = "idx_gitlab_item_retry_oldest",
                        columnList = "workspace_id, monitor_id, kind, last_attempt_at, iid"))
@IdClass(GitLabItemRetry.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GitLabItemRetry {
    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "monitor_id", nullable = false)
    private long monitorId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SyncCursorKind kind;

    @Id
    @Column(nullable = false)
    private int iid;

    @Column(name = "last_attempt_at", nullable = false)
    private Instant lastAttemptAt;

    public record Key(long workspaceId, long monitorId, SyncCursorKind kind, int iid) implements Serializable {}
}
