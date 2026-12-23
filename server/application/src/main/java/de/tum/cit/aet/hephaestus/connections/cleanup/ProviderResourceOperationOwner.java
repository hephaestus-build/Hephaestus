package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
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

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumns(
            value = {
                @JoinColumn(name = "connection_id", referencedColumnName = "id", insertable = false, updatable = false),
                @JoinColumn(
                        name = "workspace_id",
                        referencedColumnName = "workspace_id",
                        insertable = false,
                        updatable = false)
            },
            foreignKey = @ForeignKey(name = "fk_provider_resource_operation_owner_connection"))
    private Connection connection;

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

    public ProviderResourceOperationOwner(Connection connection, ProviderResourceOperation operation) {
        this.workspaceId = connection.getWorkspaceId();
        this.connectionId = Objects.requireNonNull(connection.getId());
        this.connection = connection;
        this.operationId = operation.getId();
        this.operation = operation;
        this.credentialsGeneration = connection.getCredentialsGeneration();
        this.lifecycleGeneration = connection.getLifecycleGeneration();
        this.connectionVersion = Objects.requireNonNull(connection.getVersion());
    }

    public long getWorkspaceId() {
        return workspaceId;
    }

    public Connection getConnection() {
        return connection;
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
