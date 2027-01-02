package de.tum.cit.aet.hephaestus.accounts.identities;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Provider instances are registered when sources activate, including sources with no account login. */
@WorkspaceAgnostic("Sign-in uses organization servers. Workspace servers must be requested by ID.")
@Transactional(readOnly = true)
public interface IdentityProviderRepository extends JpaRepository<IdentityProvider, Long> {
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.id = :serverId
            """)
    Optional<IdentityProviderLookup.Provider> findViewById(long serverId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.id IN :serverIds
            """)
    List<IdentityProviderLookup.Provider> findViewsByIdIn(Set<Long> serverIds);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.type = :type AND p.serverUrl = :serverUrl AND p.workspaceId IS NULL
            """)
    Optional<IdentityProviderLookup.Provider> findViewByAddress(IdentityProviderType type, ServerAddress serverUrl);

    default Optional<IdentityProviderLookup.Provider> findViewByTypeAndServerUrl(
            IdentityProviderType type, String serverUrl) {
        return ServerAddress.lookup(type.name(), serverUrl).flatMap(url -> findViewByAddress(type, url));
    }

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.type = :type
            """)
    List<IdentityProviderLookup.Provider> findViewsByType(IdentityProviderType type);

    @Query("SELECT p.id FROM IdentityProvider p WHERE p.type = :type")
    List<Long> findIdsByType(IdentityProviderType type);

    @Query(
            "SELECT p FROM IdentityProvider p WHERE p.type = :type AND p.serverUrl = :serverUrl AND p.workspaceId IS NULL")
    Optional<IdentityProvider> findByAddress(IdentityProviderType type, ServerAddress serverUrl);

    default Optional<IdentityProvider> findByTypeAndServerUrl(IdentityProviderType type, String serverUrl) {
        return ServerAddress.lookup(type.name(), serverUrl).flatMap(url -> findByAddress(type, url));
    }

    default void registerSourceInstance(String type, String serverUrl) {
        String address = ServerAddress.forProvider(type, serverUrl).value();
        insertSourceInstance(type, address, IdentityProvider.outlineOrigin(type, address));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO integration_server(type,server_url,outline_origin,created_at)
            VALUES (:type,:serverUrl,:outlineOrigin,now())
            ON CONFLICT ON CONSTRAINT uq_integration_server DO NOTHING
            """, nativeQuery = true)
    void insertSourceInstance(String type, String serverUrl, @Nullable String outlineOrigin);
}
