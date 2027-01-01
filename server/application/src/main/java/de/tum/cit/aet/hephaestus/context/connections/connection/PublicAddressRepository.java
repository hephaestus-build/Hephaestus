package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("One row for the whole instance: a CHECK allows only id = 1, and the row names no workspace")
@Transactional(readOnly = true)
interface PublicAddressRepository extends JpaRepository<PublicAddress, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM PublicAddress c WHERE c.id = :id")
    Optional<PublicAddress> lockById(@Param("id") long id);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "INSERT INTO connection_public_address (id, version) VALUES (1, 0) ON CONFLICT (id) DO NOTHING",
            nativeQuery = true)
    int insertUndecidedIfMissing();

    /** What decides whether Hephaestus may change something at a provider. */
    interface ProviderChanges {
        boolean getHeld();

        @Nullable
        String getPublicAddress();

        /** Whether an instance admin confirmed an address. A backup carries this too, so alone it proves nothing. */
        boolean getConfirmed();
    }

    @Query(
            value = "SELECT provider_changes_held AS \"held\", public_address AS \"publicAddress\","
                    + " public_address_confirmed_at IS NOT NULL AS \"confirmed\""
                    + " FROM connection_public_address WHERE id = 1",
            nativeQuery = true)
    Optional<ProviderChanges> readProviderChanges();

    /**
     * Stores the address that a recorded webhook showed, only while none is stored and no hold is set. The first of two
     * decisions at once stands.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE connection_public_address SET public_address = :address, version = version + 1"
                    + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held",
            nativeQuery = true)
    int storePublicAddressIfMissing(@Param("address") String address);

    /**
     * {@link #storePublicAddressIfMissing} for a server that starts: also only while no connection has a recorded
     * webhook, because a webhook shows the address that the database belongs to. Startup has no workspace, so row
     * security hides the webhooks from a direct query. The database function returns only whether one exists.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE connection_public_address SET public_address = :address, version = version + 1"
                    + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held"
                    + " AND NOT public.connection_webhook_recorded()",
            nativeQuery = true)
    int storePublicAddressIfMissingWithoutWebhooks(@Param("address") String address);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE connection_public_address SET provider_changes_held = TRUE, version = version + 1"
                    + " WHERE id = 1 AND public_address IS NULL AND NOT provider_changes_held",
            nativeQuery = true)
    int holdProviderChangesIfAddressMissing();
}
