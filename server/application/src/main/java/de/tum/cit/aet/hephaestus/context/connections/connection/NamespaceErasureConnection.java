package de.tum.cit.aet.hephaestus.context.connections.connection;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A selected connection of a person's live personal workspace, whose login the workspace's purge erases (#6172).
 * {@link ErasedNamespaces} writes and deletes these rows, and {@link ConnectionProvisioner} writes them for a workspace
 * that an erased person's account is bound to later. The connection id carries no foreign key, so deleting the
 * connection keeps the workspace's pending erasure. The workspace id's foreign key {@code
 * sfk_workspace_namespace_erasure_connection_workspace} deletes the rows with their workspace.
 */
@Entity
@Table(
        name = "workspace_namespace_erasure_connection",
        indexes = @Index(name = "idx_workspace_namespace_erasure_connection_workspace", columnList = "workspace_id"))
@IdClass(NamespaceErasureConnection.Key.class)
@Getter
@NoArgsConstructor
class NamespaceErasureConnection {

    @Id
    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Id
    @Column(name = "connection_id", nullable = false)
    private Long connectionId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private @Nullable Long workspaceId;
        private @Nullable Long connectionId;
    }
}
