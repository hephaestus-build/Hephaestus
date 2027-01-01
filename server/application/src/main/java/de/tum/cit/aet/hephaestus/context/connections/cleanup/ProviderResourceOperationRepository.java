package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Unresolved pseudonymous provider identities survive deletion of their former owners")
@Transactional(readOnly = true)
public interface ProviderResourceOperationRepository extends JpaRepository<ProviderResourceOperation, UUID> {
    /** The removals of this organization, and those that no organization owns any more. */
    String OWN_OR_ORPHAN =
            "(EXISTS (SELECT 1 FROM ProviderResourceOperationOwner ref WHERE ref.operationId = r.id) OR function('provider_resource_has_owner' as Boolean, r.id) = false)";

    /** Takes the maintenance barrier for the transaction; false while a migration runs or waits. Reads no table. */
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    @WorkspaceAgnostic("An instance admin reads the removals of the organization and those without an owner")
    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView(r.id, r.identityHash, r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash, r.state, r.createdAt) FROM ProviderResourceOperation r WHERE "
                    + OWN_OR_ORPHAN)
    Page<ProviderResourceOperationView> readPage(Pageable pageable);

    @Query(value = "SELECT true FROM pg_advisory_xact_lock(hashtextextended(:identity, 101))", nativeQuery = true)
    boolean lockIdentity(String identity);

    boolean existsByKindAndOriginAndResourceTypeAndParentId(
            IntegrationKind kind, String origin, ResourceType resourceType, String parentId);

    Optional<ProviderResourceOperation> findByIdentityHash(String identityHash);

    /** Whether a connection of any organization still owns the removal. */
    @Query(value = "SELECT public.provider_resource_has_owner(:operationId)", nativeQuery = true)
    boolean hasOwner(UUID operationId);

    @WorkspaceAgnostic("Each organization takes its own due removals and those without an owner")
    @Query("SELECT r.id FROM ProviderResourceOperation r WHERE r.state <> :excluded AND r.nextAttemptAt <= :now AND "
            + OWN_OR_ORPHAN
            + " ORDER BY r.nextAttemptAt")
    List<UUID> findDue(ProviderResourceOperationState excluded, Instant now, Limit limit);

    @Query(
            "SELECT r.kind AS kind, r.state AS state, count(r) AS amount FROM ProviderResourceOperation r GROUP BY r.kind, r.state")
    List<OpenCount> countOpenByKindAndState();

    interface OpenCount {
        IntegrationKind getKind();

        ProviderResourceOperationState getState();

        long getAmount();
    }
}
