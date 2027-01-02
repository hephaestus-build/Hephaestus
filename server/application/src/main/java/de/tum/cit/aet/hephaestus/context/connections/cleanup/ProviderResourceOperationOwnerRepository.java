package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.Owner;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ProviderResourceOperationOwnerRepository
        extends JpaRepository<ProviderResourceOperationOwner, ProviderResourceOperationOwner.Key> {
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView(r.id, r.identityHash, r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash, r.state, r.createdAt) FROM ProviderResourceOperationOwner ref JOIN ref.operation r WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId")
    Page<ProviderResourceOperationView> readForConnection(long workspaceId, long connectionId, Pageable pageable);

    /** The keys of the connections that own these operations. Bind the workspace of each one to read or delete it. */
    @NativeQuery("""
            SELECT operation_id, connection_id, workspace_id
            FROM public.operation_owners(CAST(:operationIds AS uuid[])) ORDER BY workspace_id, connection_id
            """)
    List<Owner> readOwners(UUID[] operationIds);

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource(r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash) FROM ProviderResourceOperationOwner ref JOIN ref.operation r WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId")
    List<ProviderResource> readResources(long workspaceId, long connectionId);

    /** Reads each operation with its owner. A removal deletes both when it ends, so a second read can find none. */
    @Query(
            "SELECT ref FROM ProviderResourceOperationOwner ref JOIN FETCH ref.operation WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId")
    List<ProviderResourceOperationOwner> findByWorkspaceIdAndConnectionId(long workspaceId, long connectionId);

    /** Reads the operation with its owner, as {@link #findByWorkspaceIdAndConnectionId} does. */
    @Query(
            "SELECT ref FROM ProviderResourceOperationOwner ref JOIN FETCH ref.operation WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId AND ref.operationId = :operationId")
    Optional<ProviderResourceOperationOwner> findByWorkspaceIdAndConnectionIdAndOperation_Id(
            long workspaceId, long connectionId, UUID operationId);

    List<ProviderResourceOperationOwner> findByWorkspaceIdAndOperationId(long workspaceId, UUID operationId);

    /** The operations alone: they belong to no workspace, so they can outlive a visit to this one. */
    @Query(
            "SELECT r FROM ProviderResourceOperationOwner ref JOIN ref.operation r WHERE ref.workspaceId = :workspaceId AND ref.connectionId = :connectionId")
    List<ProviderResourceOperation> findOperations(long workspaceId, long connectionId);
}
