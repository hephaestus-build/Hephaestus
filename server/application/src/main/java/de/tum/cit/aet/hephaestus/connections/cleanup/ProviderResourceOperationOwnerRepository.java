package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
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
            "SELECT new de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationView(r.id, r.identityHash, r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash, r.state, r.createdAt) FROM ProviderResourceOperationOwner ref JOIN ref.operation r WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId")
    Page<ProviderResourceOperationView> readForConnection(long workspaceId, long connectionId, Pageable pageable);

    record OwnerRow(UUID operationId, long connectionId, long workspaceId) {}

    @WorkspaceAgnostic("Instance-admin read batches only the ownership links of the current operation page")
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationOwnerRepository$OwnerRow(ref.operation.id, ref.connectionId, ref.workspaceId) FROM ProviderResourceOperationOwner ref WHERE ref.operation.id IN :operationIds")
    List<OwnerRow> readOwners(Collection<UUID> operationIds);

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter$Resource(r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash) FROM ProviderResourceOperationOwner ref JOIN ref.operation r WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId")
    List<Resource> readResources(long workspaceId, long connectionId);

    List<ProviderResourceOperationOwner> findByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    Optional<ProviderResourceOperationOwner> findByWorkspaceIdAndConnectionIdAndOperation_Id(
            long workspaceId, long connectionId, UUID operationId);

    @WorkspaceAgnostic("Dispatch resolves credentials only through surviving scoped ownership references")
    @Query(
            "SELECT ref FROM ProviderResourceOperationOwner ref WHERE ref.operation.id = :operationId ORDER BY ref.workspaceId, ref.connectionId")
    List<ProviderResourceOperationOwner> findByOperation_Id(UUID operationId);
}
