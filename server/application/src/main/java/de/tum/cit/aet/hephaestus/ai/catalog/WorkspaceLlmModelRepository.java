package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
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

@Transactional(readOnly = true)
public interface WorkspaceLlmModelRepository extends JpaRepository<WorkspaceLlmModel, Long> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM WorkspaceLlmModel m WHERE m.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    List<WorkspaceLlmModel> findByWorkspaceId(Long workspaceId);

    /** Read live membership without returning a model from the persistence context. */
    @Query(
            "SELECT m.callPoolId FROM WorkspaceLlmModel m WHERE m.id = :id AND m.connection.id = :connectionId AND m.workspaceId = :workspaceId")
    Optional<Long> findCallPoolId(
            @Param("id") Long id, @Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);

    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection WHERE m.workspaceId = :workspaceId ORDER BY"
            + " m.id")
    List<WorkspaceLlmModel> findByWorkspaceIdWithConnection(@Param("workspaceId") Long workspaceId);

    boolean existsByConnectionIdAndWorkspaceIdAndUpstreamModelId(
            Long connectionId, Long workspaceId, String upstreamModelId);

    Optional<WorkspaceLlmModel> findByWorkspaceIdAndSlug(Long workspaceId, String slug);

    /** Tenancy-safe lookup for a client-supplied id (path variable) — never trust a bare {@code findById}. */
    Optional<WorkspaceLlmModel> findByIdAndWorkspaceId(Long id, Long workspaceId);

    /**
     * {@code connection} is fetched eagerly because callers map the entity to a DTO after the
     * transaction closes and OSIV is off.
     */
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection WHERE m.id = :id AND m.workspaceId ="
            + " :workspaceId")
    Optional<WorkspaceLlmModel> findByIdAndWorkspaceIdWithConnection(
            @Param("id") Long id, @Param("workspaceId") Long workspaceId);

    /** Serializes the workspace model's combined activation and price replacement. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection "
            + "WHERE m.id = :id AND m.workspaceId = :workspaceId")
    Optional<WorkspaceLlmModel> findByIdAndWorkspaceIdForUpdate(
            @Param("id") Long id, @Param("workspaceId") Long workspaceId);

    boolean existsByConnectionIdAndWorkspaceId(Long connectionId, Long workspaceId);

    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection c "
            + "WHERE m.workspaceId = :workspaceId AND m.enabled = true AND c.enabled = true ORDER BY m.id")
    List<WorkspaceLlmModel> findEnabledWithEnabledConnection(@Param("workspaceId") Long workspaceId);

    @WorkspaceAgnostic("Instance-admin pool list shows every workspace's own models")
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection ORDER BY m.id")
    List<WorkspaceLlmModel> findAllForCallPools();

    /** Sets only the discovered limits: an admin's columns are not part of the statement. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkspaceLlmModel m SET m.discoveredContextWindow = :contextWindow,"
            + " m.discoveredMaxOutputTokens = :maxOutputTokens WHERE m.workspaceId = :workspaceId AND m.connection.id = :connectionId"
            + " AND m.upstreamModelId = :upstreamModelId")
    int recordDiscoveredLimits(
            @Param("workspaceId") Long workspaceId,
            @Param("connectionId") Long connectionId,
            @Param("upstreamModelId") String upstreamModelId,
            @Param("contextWindow") @Nullable Integer contextWindow,
            @Param("maxOutputTokens") @Nullable Integer maxOutputTokens);

    @Query("SELECT m.upstreamModelId FROM WorkspaceLlmModel m"
            + " WHERE m.connection.id = :connectionId AND m.workspaceId = :workspaceId")
    List<String> findUpstreamModelIdsByConnectionIdAndWorkspaceId(
            @Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);

    @WorkspaceAgnostic("The model limits health indicator counts unknown limits across workspaces")
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection c"
            + " WHERE m.enabled = true AND c.enabled = true ORDER BY m.id")
    List<WorkspaceLlmModel> findAllEnabledWithEnabledConnection();

    @Query("SELECT m.id FROM WorkspaceLlmModel m"
            + " WHERE m.connection.id = :connectionId AND m.workspaceId = :workspaceId ORDER BY m.id")
    List<Long> findIdsByConnectionIdAndWorkspaceId(
            @Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);
}
