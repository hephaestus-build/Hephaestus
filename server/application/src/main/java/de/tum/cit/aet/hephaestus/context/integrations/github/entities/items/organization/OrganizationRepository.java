package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for git provider organization entities (GitHub organizations, GitLab groups).
 *
 * <p>Login is <strong>not</strong> globally unique: an organization {@code HephaestusTest} can
 * exist on github.com and a group {@code hephaestustest} can simultaneously exist on
 * gitlab.lrz.de. The bare {@code findByLoginIgnoreCase(login)} method is intentionally
 * absent — every lookup must provider-scope (by id or by type+server) to avoid
 * {@code NonUniqueResultException} (ADR 0012).
 */
@Transactional(readOnly = true)
public interface OrganizationRepository extends JpaRepository<Organization, Long> {
    /** Serialize releases with other releases and with the foreign key check of a new link. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = "SELECT * FROM github.organization WHERE id IN (:ids) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Organization> findAllByIdForUpdate(Collection<Long> ids);

    @WorkspaceAgnostic("A released organization retains its teams while any workspace still uses it")
    @Query(
            value =
                    "SELECT EXISTS (SELECT 1 FROM github.workspace_organization WHERE organization_id = :organizationId)",
            nativeQuery = true)
    boolean stillLinked(long organizationId);

    @Query("SELECT o.id FROM Organization o WHERE o.nativeId = :nativeId AND o.serverId = :serverId")
    Optional<Long> findIdByNativeIdAndServerId(@Param("nativeId") Long nativeId, @Param("serverId") Long serverId);

    Optional<Organization> findByNativeIdAndServerId(Long nativeId, Long serverId);

    Optional<Organization> findByLoginIgnoreCaseAndServerId(String login, Long serverId);

    /**
     * Lookup among the providers of one kind, whose IDs Accounts names. Use this from kind-specific code paths
     * where the specific provider instance may not be known (e.g. github.com is the only
     * GitHub instance today, so the kind alone disambiguates). For GitLab where multiple
     * instances may host the same login, prefer
     * {@link #findByLoginIgnoreCaseAndServerId(String, Long)} with a workspace-derived
     * provider id.
     */
    Optional<Organization> findByLoginIgnoreCaseAndServerIdIn(String login, Collection<Long> serverIds);

    /** Inserts the organization unless a concurrent writer already did; the caller then reads it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO github.organization (native_id, server_id, login)
        VALUES (:nativeId, :serverId, :login)
        ON CONFLICT (server_id, native_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("nativeId") Long nativeId, @Param("serverId") Long serverId, @Param("login") String login);

    /**
     * Upsert an organization using PostgreSQL ON CONFLICT.
     * <p>
     * The {@code id} column is auto-generated on insert. On conflict (server_id, native_id),
     * the existing row is updated.
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO github.organization (native_id, server_id, login, name, avatar_url, html_url)
        VALUES (:nativeId, :serverId, :login, :name, :avatarUrl, :htmlUrl)
        ON CONFLICT (server_id, native_id) DO UPDATE SET
            login = EXCLUDED.login,
            name = EXCLUDED.name,
            avatar_url = EXCLUDED.avatar_url,
            html_url = EXCLUDED.html_url
        """, nativeQuery = true)
    void upsert(
            @Param("nativeId") Long nativeId,
            @Param("serverId") Long serverId,
            @Param("login") String login,
            @Param("name") String name,
            @Param("avatarUrl") @Nullable String avatarUrl,
            @Param("htmlUrl") @Nullable String htmlUrl);
}
