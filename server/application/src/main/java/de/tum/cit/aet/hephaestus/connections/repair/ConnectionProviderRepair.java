package de.tum.cit.aet.hephaestus.connections.repair;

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
@Table(name = "connection_provider_repair")
@IdClass(ConnectionProviderRepair.Key.class)
public class ConnectionProviderRepair {
    /** Hibernate takes the parts of a key in the order of their names. */
    record Key(long connectionId, UUID repairId, long workspaceId) implements Serializable {}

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
            foreignKey = @ForeignKey(name = "fk_connection_provider_repair_owner"))
    private Connection connection;

    @Id
    @Column(name = "repair_id", nullable = false, updatable = false)
    private UUID repairId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "repair_id", insertable = false, updatable = false)
    private ProviderResourceRepair repair;

    @Column(name = "credentials_generation", nullable = false, updatable = false)
    private long credentialsGeneration;

    @Column(name = "lifecycle_generation", nullable = false, updatable = false)
    private long lifecycleGeneration;

    @Column(name = "connection_version", nullable = false, updatable = false)
    private long connectionVersion;

    protected ConnectionProviderRepair() {}

    public ConnectionProviderRepair(Connection connection, ProviderResourceRepair repair) {
        this.workspaceId = connection.getWorkspaceId();
        this.connectionId = Objects.requireNonNull(connection.getId());
        this.connection = connection;
        this.repairId = repair.getId();
        this.repair = repair;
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

    public ProviderResourceRepair getRepair() {
        return repair;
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
