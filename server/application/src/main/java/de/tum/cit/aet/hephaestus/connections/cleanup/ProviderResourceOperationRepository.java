package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.platform.persistence.MaintenanceBarrier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Unresolved pseudonymous provider identities survive deletion of their former owners")
public interface ProviderResourceOperationRepository extends JpaRepository<ProviderResourceOperation, UUID> {

    /** Takes the maintenance barrier for the transaction; false while a migration runs or waits. Reads no table. */
    @Query(value = "SELECT " + MaintenanceBarrier.LIFTED, nativeQuery = true)
    boolean maintenanceBarrierLifted();

    @Query(
            "SELECT new de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperationView(r.id, r.identityHash, r.kind, r.origin, r.resourceType, r.parentId, r.resourceId, r.ownershipHash, r.state, r.createdAt) FROM ProviderResourceOperation r")
    Page<ProviderResourceOperationView> readPage(Pageable pageable);

    @Query(value = "SELECT true FROM pg_advisory_xact_lock(hashtextextended(:identity, 101))", nativeQuery = true)
    boolean lockIdentity(String identity);

    boolean existsByKindAndOriginAndResourceTypeAndParentId(
            IntegrationKind kind, String origin, ResourceType resourceType, String parentId);

    Optional<ProviderResourceOperation> findByIdentityHash(String identityHash);

    List<ProviderResourceOperation> findFirst100ByStateNotAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
            ProviderResourceOperationState excluded, Instant now);

    @Transactional(readOnly = true)
    @Query(
            "SELECT r.kind AS kind, r.state AS state, count(r) AS amount FROM ProviderResourceOperation r GROUP BY r.kind, r.state")
    List<OpenCount> countOpenByKindAndState();

    interface OpenCount {
        IntegrationKind getKind();

        ProviderResourceOperationState getState();

        long getAmount();
    }
}
