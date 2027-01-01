package de.tum.cit.aet.hephaestus.work.integrations.github.organization;

import java.util.Collection;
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
    @Query("SELECT o.id FROM Organization o WHERE o.nativeId = :nativeId AND o.providerId = :providerId")
    Optional<Long> findIdByNativeIdAndProviderId(
            @Param("nativeId") Long nativeId, @Param("providerId") Long providerId);

    Optional<Organization> findByNativeIdAndProviderId(Long nativeId, Long providerId);

    Optional<Organization> findByLoginIgnoreCaseAndProviderId(String login, Long providerId);

    /**
     * Lookup among the providers of one kind, whose IDs Accounts names. Use this from kind-specific code paths
     * where the specific provider instance may not be known (e.g. github.com is the only
     * GitHub instance today, so the kind alone disambiguates). For GitLab where multiple
     * instances may host the same login, prefer
     * {@link #findByLoginIgnoreCaseAndProviderId(String, Long)} with a workspace-derived
     * provider id.
     */
    Optional<Organization> findByLoginIgnoreCaseAndProviderIdIn(String login, Collection<Long> providerIds);

    /** Inserts the organization unless a concurrent writer already did; the caller then reads it. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO github.organization (native_id, provider_id, login)
        VALUES (:nativeId, :providerId, :login)
        ON CONFLICT (provider_id, native_id) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("nativeId") Long nativeId, @Param("providerId") Long providerId, @Param("login") String login);

    /**
     * Upsert an organization using PostgreSQL ON CONFLICT.
     * <p>
     * The {@code id} column is auto-generated on insert. On conflict (provider_id, native_id),
     * the existing row is updated.
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO github.organization (native_id, provider_id, login, name, avatar_url, html_url)
        VALUES (:nativeId, :providerId, :login, :name, :avatarUrl, :htmlUrl)
        ON CONFLICT (provider_id, native_id) DO UPDATE SET
            login = EXCLUDED.login,
            name = EXCLUDED.name,
            avatar_url = EXCLUDED.avatar_url,
            html_url = EXCLUDED.html_url
        """, nativeQuery = true)
    void upsert(
            @Param("nativeId") Long nativeId,
            @Param("providerId") Long providerId,
            @Param("login") String login,
            @Param("name") String name,
            @Param("avatarUrl") @Nullable String avatarUrl,
            @Param("htmlUrl") @Nullable String htmlUrl);
}
