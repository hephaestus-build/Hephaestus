package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Instance LLM connection catalog is global (app_admin-owned), not tenant-scoped.")
@Transactional(readOnly = true)
public interface LlmConnectionRepository extends JpaRepository<LlmConnection, Long> {
    Optional<LlmConnection> findBySlug(String slug);

    @Query("SELECT c.slug FROM LlmConnection c")
    List<String> findSlugs();

    /**
     * An update writes every column back, so it locks the row: a system key rotation that resealed the key meanwhile
     * would otherwise get the value under the earlier key back.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM LlmConnection c WHERE c.id = :id")
    Optional<LlmConnection> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT new de.tum.cit.aet.hephaestus.ai.catalog.SealedProbeTarget("
            + "c.baseUrl, c.authMode, c.sealedApiKey, c.apiProtocol, c.slug) "
            + "FROM LlmConnection c WHERE c.id = :id")
    Optional<SealedProbeTarget> findProbeTargetById(@Param("id") Long id);

    boolean existsByIdAndKeyRefusedAtIsNotNull(Long id);

    /** Not through the entity: this is no change by an administrator, so {@code updatedAt} stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LlmConnection c SET c.keyRefusedAt = :at WHERE c.id = :id")
    void setKeyRefusedAt(@Param("id") Long id, @Param("at") @Nullable Instant at);

    /** Every row, locked, for the system key rotation ({@code SystemKeyRotation}). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT x FROM LlmConnection x ORDER BY x.id")
    List<LlmConnection> lockAllForKeyRotation();

    boolean existsBySealedApiKeyIsNotNull();
}
