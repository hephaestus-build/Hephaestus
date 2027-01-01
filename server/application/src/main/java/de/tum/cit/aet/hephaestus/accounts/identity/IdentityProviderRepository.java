package de.tum.cit.aet.hephaestus.accounts.identity;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

/** Provider instances are registered when sources activate, including sources with no account login. */
@WorkspaceAgnostic("Sign-in uses organization servers. Workspace servers must be requested by ID.")
public interface IdentityProviderRepository extends JpaRepository<IdentityProvider, Long> {
    @Transactional(readOnly = true)
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.id = :providerId
            """)
    Optional<IdentityProviderLookup.Provider> findViewById(long providerId);

    @Transactional(readOnly = true)
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.id IN :providerIds
            """)
    List<IdentityProviderLookup.Provider> findViewsByIdIn(Set<Long> providerIds);

    @Transactional(readOnly = true)
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.type = :type AND p.serverUrl = :serverUrl AND p.workspaceId IS NULL
            """)
    Optional<IdentityProviderLookup.Provider> findViewByTypeAndServerUrl(IdentityProviderType type, String serverUrl);

    @Transactional(readOnly = true)
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup$Provider(
                p.id, p.type, p.serverUrl, p.workspaceId)
            FROM IdentityProvider p WHERE p.type = :type
            """)
    List<IdentityProviderLookup.Provider> findViewsByType(IdentityProviderType type);

    @Transactional(readOnly = true)
    @Query("SELECT p.id FROM IdentityProvider p WHERE p.type = :type")
    List<Long> findIdsByType(IdentityProviderType type);

    @Transactional(readOnly = true)
    @Query(
            "SELECT p FROM IdentityProvider p WHERE p.type = :type AND p.serverUrl = :serverUrl AND p.workspaceId IS NULL")
    Optional<IdentityProvider> findByTypeAndServerUrl(IdentityProviderType type, String serverUrl);

    default void registerSourceInstance(String type, String serverUrl) {
        insertSourceInstance(type, serverUrl, IdentityProvider.outlineOrigin(type, serverUrl));
    }

    @Modifying
    @Query(value = """
            INSERT INTO integration_server(type,server_url,outline_origin,created_at)
            VALUES (:type,:serverUrl,:outlineOrigin,now())
            ON CONFLICT(organization_id,workspace_id,type,server_url) DO NOTHING
            """, nativeQuery = true)
    void insertSourceInstance(String type, String serverUrl, @Nullable String outlineOrigin);
}
