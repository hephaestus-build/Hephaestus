package de.tum.cit.aet.hephaestus.connections.removal;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProviderResourceOperationOwnerRepository
        extends JpaRepository<ProviderResourceOperationOwner, ProviderResourceOperationOwner.Key> {
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperationView(r.id, r.identityHash, r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash, r.state, r.createdAt) FROM ProviderResourceOperationOwner ref JOIN ref.operation r WHERE ref.workspaceId = :workspaceId AND ref.connection.id = :connectionId")
    Page<ProviderResourceOperationView> readForConnection(long workspaceId, long connectionId, Pageable pageable);

    record OwnerRow(
            UUID operationId, long connectionId, long workspaceId, ConnectionConfig config, ConnectionState state) {}

    @WorkspaceAgnostic("Instance-admin read batches only the ownership links of the current operation page")
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperationOwnerRepository$OwnerRow(ref.operation.id, c.id, ref.workspaceId, c.config, c.state) FROM ProviderResourceOperationOwner ref JOIN ref.connection c WHERE ref.operation.id IN :operationIds")
    List<OwnerRow> readOwners(Collection<UUID> operationIds);

    @WorkspaceAgnostic(
            "Instance-admin read batches active replacement connections only in the current page's owning workspaces")
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperationOwnerRepository$OwnerRow(ref.operation.id, c.id, ref.workspaceId, c.config, c.state) FROM ProviderResourceOperationOwner ref JOIN Connection c ON c.workspaceId = ref.workspaceId AND c.kind = ref.operation.kind WHERE ref.operation.id IN :operationIds AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE")
    List<OwnerRow> readReplacementCandidates(Collection<UUID> operationIds);

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperationOwnerRepository$OwnerRow(ref.operation.id, c.id, ref.workspaceId, c.config, c.state) FROM ProviderResourceOperationOwner ref JOIN Connection c ON c.workspaceId = ref.workspaceId AND c.kind = ref.operation.kind WHERE ref.workspaceId = :workspaceId AND c.workspaceId = :workspaceId AND ref.connection.id = :connectionId AND ref.operation.id IN :operationIds AND c.state = de.tum.cit.aet.hephaestus.connections.connection.ConnectionState.ACTIVE")
    List<OwnerRow> readConnectionReplacementCandidates(
            long workspaceId, long connectionId, Collection<UUID> operationIds);

    List<ProviderResourceOperationOwner> findByWorkspaceIdAndConnection_Id(long workspaceId, long connectionId);

    Optional<ProviderResourceOperationOwner> findByWorkspaceIdAndConnection_IdAndOperation_Id(
            long workspaceId, long connectionId, UUID operationId);

    @WorkspaceAgnostic("Dispatch resolves credentials only through surviving scoped ownership references")
    @Query(
            "SELECT ref FROM ProviderResourceOperationOwner ref WHERE ref.operation.id = :operationId ORDER BY ref.workspaceId, ref.connectionId")
    List<ProviderResourceOperationOwner> findByOperation_Id(UUID operationId);
}
