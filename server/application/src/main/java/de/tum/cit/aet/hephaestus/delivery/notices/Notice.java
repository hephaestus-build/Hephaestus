package de.tum.cit.aet.hephaestus.delivery.notices;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A recurrence replaces the last recovery. No message or recipient belongs to the notice. */
@Entity
@Table(name = "notice", indexes = @Index(name = "idx_notice_connection", columnList = "connection_id, workspace_id"))
@IdClass(Notice.Key.class)
class Notice {
    public record Key(long workspaceId, IntegrationKind tool, ConnectionProblemType cause) {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 48)
    private IntegrationKind tool;

    @Id
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 48)
    private ConnectionProblemType cause;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 48)
    private ConnectionProblemAction action;

    @Column(name = "connection_id", nullable = false)
    private long connectionId;

    @Column(nullable = false)
    private long revision;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    @Column(name = "closed_at")
    private @Nullable Instant closedAt;

    Key key() {
        return new Key(workspaceId, tool, cause);
    }

    long connectionId() {
        return connectionId;
    }

    void recover(Instant now) {
        if (closedAt == null) closedAt = now;
    }

    void report(long source, long version, ConnectionProblemAction repair, Instant since) {
        if (connectionId != source
                || revision != version
                || closedAt != null
                || (cause == ConnectionProblemType.CREDENTIAL_UNREADABLE && !openedAt.equals(since))) {
            connectionId = source;
            revision = version;
            openedAt = since;
            closedAt = null;
        }
        action = repair;
    }
}
