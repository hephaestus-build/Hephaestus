package de.tum.cit.aet.hephaestus.connections.cleanup;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;

/** Scoped authorization reference. Deleting it must never delete the unresolved provider identity. */
@Entity
@Table(name = "provider_resource_operation_owner")
@IdClass(ProviderResourceOperationOwner.Key.class)
public class ProviderResourceOperationOwner {
    /** The primary key has its columns in this order. The workspace is first, so a read by workspace uses its index. */
    record Key(long workspaceId, long connectionId, UUID operationId) implements Serializable {}

    @Id
    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Id
    @Column(name = "connection_id", nullable = false, updatable = false)
    private long connectionId;

    @Id
    @Column(name = "operation_id", nullable = false, updatable = false)
    private UUID operationId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "operation_id", insertable = false, updatable = false)
    private ProviderResourceOperation operation;

    @Column(name = "credentials_generation", nullable = false, updatable = false)
    private long credentialsGeneration;

    @Column(name = "lifecycle_generation", nullable = false, updatable = false)
    private long lifecycleGeneration;

    @Column(name = "connection_version", nullable = false, updatable = false)
    private long connectionVersion;

    protected ProviderResourceOperationOwner() {}

    public ProviderResourceOperationOwner(RequestingConnection connection, ProviderResourceOperation operation) {
        this.workspaceId = connection.workspaceId();
        this.connectionId = connection.connectionId();
        this.operationId = operation.getId();
        this.operation = operation;
        this.credentialsGeneration = connection.credentialsGeneration();
        this.lifecycleGeneration = connection.lifecycleGeneration();
        this.connectionVersion = connection.version();
    }

    public long getWorkspaceId() {
        return workspaceId;
    }

    public long getConnectionId() {
        return connectionId;
    }

    /** The connection as it was when it requested this. */
    RequestingConnection requestedBy() {
        return new RequestingConnection(
                workspaceId, connectionId, lifecycleGeneration, credentialsGeneration, connectionVersion);
    }

    public ProviderResourceOperation getOperation() {
        return operation;
    }

    public long getConnectionVersion() {
        return connectionVersion;
    }

    public long getLifecycleGeneration() {
        return lifecycleGeneration;
    }

    public long getCredentialsGeneration() {
        return credentialsGeneration;
    }
}
