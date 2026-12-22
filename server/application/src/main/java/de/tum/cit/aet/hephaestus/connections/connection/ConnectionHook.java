package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.HookSet.Target;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One hook of a {@link ConnectionHookRegistration}. It repeats the target, so a set cannot mix targets. */
@Entity
@Table(
        name = "connection_hook",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_connection_hook_project",
                        columnNames = {"registration_id", "workspace_id", "target", "project_id"}),
        indexes = @Index(name = "idx_connection_hook_native", columnList = "native_id, target"))
public class ConnectionHook {
    @Id
    private UUID id;

    @Column(name = "registration_id", nullable = false, updatable = false)
    private UUID registrationId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private Target target;

    @Column(name = "project_id", updatable = false)
    private @Nullable Long projectId;

    @Column(name = "native_id", nullable = false, updatable = false)
    private String nativeId;

    @Column(name = "ownership_hash", updatable = false, length = 64)
    private @Nullable String ownershipHash;

    protected ConnectionHook() {}

    ConnectionHook(UUID registrationId, long workspaceId, Target target, HookSet.Hook hook) {
        this.id = hook.id();
        this.registrationId = registrationId;
        this.workspaceId = workspaceId;
        this.target = target;
        this.projectId = hook.projectId();
        this.nativeId = hook.nativeId();
        this.ownershipHash = hook.ownershipHash();
    }

    public UUID getId() {
        return id;
    }
}
