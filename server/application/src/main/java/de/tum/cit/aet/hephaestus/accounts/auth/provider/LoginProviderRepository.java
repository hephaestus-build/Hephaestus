package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Instance-scoped login providers. Not workspace-scoped — sign-in options are global to the
 * deployment, hence {@link WorkspaceAgnostic}.
 */
@Repository
@WorkspaceAgnostic("Login providers are instance-global sign-in options, not workspace-scoped")
public interface LoginProviderRepository extends JpaRepository<LoginProvider, Long> {
    Optional<LoginProvider> findByRegistrationId(String registrationId);

    boolean existsByRegistrationId(String registrationId);

    /**
     * Serializes the changes that depend on the other providers, until the surrounding transaction ends. Servers that
     * start at once seed one after the other, so the second finds the first one's rows instead of failing on their
     * unique registration id. Admins who disable or delete providers at once go one after the other, so the second
     * sees that only one is left. Taken before the lock of a row. The two-integer key space of ADR 0017 native auth
     * ({@code classId=17}); {@code objId=2} is this lock.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(17, 2)", nativeQuery = true)
    void acquireProvidersLock();

    /** One login app per SCM instance (uq on {@code type + base_url}) — guards seeding against duplicates. */
    boolean existsByTypeAndBaseUrl(LoginProvider.ProviderType type, String baseUrl);

    Optional<LoginProvider> findByTypeAndBaseUrl(LoginProvider.ProviderType type, String baseUrl);

    List<LoginProvider> findByTypeAndBaseUrlIn(LoginProvider.ProviderType type, List<String> baseUrls);

    /** Enabled providers, ordered for a stable login-page display. */
    List<LoginProvider> findByEnabledTrueOrderByDisplayNameAsc();

    /** Every row, locked, for the system key rotation ({@code SystemKeyRotation}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT x FROM LoginProvider x ORDER BY x.id")
    List<LoginProvider> lockAllForKeyRotation();

    /**
     * An update writes every column back, so it locks the row: a system key rotation that resealed the secret meanwhile
     * would otherwise get the value under the earlier key back.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM LoginProvider p WHERE p.registrationId = :registrationId")
    Optional<LoginProvider> findByRegistrationIdForUpdate(@Param("registrationId") String registrationId);

    /** The row, share-locked until the caller's transaction ends, so no admin change commits meanwhile. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT p FROM LoginProvider p WHERE p.registrationId = :registrationId")
    Optional<LoginProvider> findByRegistrationIdForShare(@Param("registrationId") String registrationId);
}
