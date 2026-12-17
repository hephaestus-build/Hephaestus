package de.tum.cit.aet.hephaestus.agent.catalog;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkspaceLlmModelRepository extends JpaRepository<WorkspaceLlmModel, Long> {
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM WorkspaceLlmModel m WHERE m.workspace.id = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    List<WorkspaceLlmModel> findByWorkspaceId(Long workspaceId);

    /** Read live membership without returning a model from the persistence context. */
    @Query(
            "SELECT m.callPoolId FROM WorkspaceLlmModel m WHERE m.id = :id AND m.connection.id = :connectionId AND m.workspace.id = :workspaceId")
    Optional<Long> findCallPoolId(
            @Param("id") Long id, @Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);

    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection WHERE m.workspace.id = :workspaceId ORDER BY"
            + " m.id")
    List<WorkspaceLlmModel> findByWorkspaceIdWithConnection(@Param("workspaceId") Long workspaceId);

    boolean existsByConnectionIdAndWorkspaceIdAndUpstreamModelId(
            Long connectionId, Long workspaceId, String upstreamModelId);

    Optional<WorkspaceLlmModel> findByWorkspaceIdAndSlug(Long workspaceId, String slug);

    /** The own-provider mirror of {@code LlmModelRepository#findByUpstreamModelId}, scoped to one tenant. */
    List<WorkspaceLlmModel> findByWorkspaceIdAndUpstreamModelId(Long workspaceId, String upstreamModelId);

    /** Tenancy-safe lookup for a client-supplied id (path variable) — never trust a bare {@code findById}. */
    Optional<WorkspaceLlmModel> findByIdAndWorkspaceId(Long id, Long workspaceId);

    /**
     * {@code connection} is fetched eagerly because callers map the entity to a DTO after the
     * transaction closes and OSIV is off.
     */
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection WHERE m.id = :id AND m.workspace.id ="
            + " :workspaceId")
    Optional<WorkspaceLlmModel> findByIdAndWorkspaceIdWithConnection(
            @Param("id") Long id, @Param("workspaceId") Long workspaceId);

    /** Serializes the workspace model's combined activation and price replacement. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection "
            + "WHERE m.id = :id AND m.workspace.id = :workspaceId")
    Optional<WorkspaceLlmModel> findByIdAndWorkspaceIdForUpdate(
            @Param("id") Long id, @Param("workspaceId") Long workspaceId);

    boolean existsByConnectionIdAndWorkspaceId(Long connectionId, Long workspaceId);

    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection c "
            + "WHERE m.workspace.id = :workspaceId AND m.enabled = true AND c.enabled = true ORDER BY m.id")
    List<WorkspaceLlmModel> findEnabledWithEnabledConnection(@Param("workspaceId") Long workspaceId);

    @WorkspaceAgnostic("Instance-admin pool editor lists every workspace's own models")
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection JOIN FETCH m.workspace ORDER BY m.id")
    List<WorkspaceLlmModel> findAllForCallPools();

    @WorkspaceAgnostic("Instance-admin pool editor removes the pool's models, in any workspace")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkspaceLlmModel m SET m.callPoolId = NULL WHERE m.callPoolId = :poolId")
    int leaveCallPool(@Param("poolId") Long poolId);

    @WorkspaceAgnostic("Instance-admin pool editor puts models of any workspace into a pool")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkspaceLlmModel m SET m.callPoolId = :poolId WHERE m.id IN :ids")
    int joinCallPool(@Param("poolId") Long poolId, @Param("ids") Collection<Long> ids);

    /** Sets only the discovered limits: an admin's columns are not part of the statement. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkspaceLlmModel m SET m.discoveredContextWindow = :contextWindow,"
            + " m.discoveredMaxOutputTokens = :maxOutputTokens WHERE m.workspace.id = :workspaceId AND m.connection.id = :connectionId"
            + " AND m.upstreamModelId = :upstreamModelId")
    int recordDiscoveredLimits(
            @Param("workspaceId") Long workspaceId,
            @Param("connectionId") Long connectionId,
            @Param("upstreamModelId") String upstreamModelId,
            @Param("contextWindow") @Nullable Integer contextWindow,
            @Param("maxOutputTokens") @Nullable Integer maxOutputTokens);

    @Query("SELECT m.upstreamModelId FROM WorkspaceLlmModel m"
            + " WHERE m.connection.id = :connectionId AND m.workspace.id = :workspaceId")
    List<String> findUpstreamModelIdsByConnectionIdAndWorkspaceId(
            @Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);

    @WorkspaceAgnostic("Startup limit discovery finds every workspace's enabled models whose limits are unknown")
    @Query("SELECT m FROM WorkspaceLlmModel m JOIN FETCH m.connection c JOIN FETCH m.workspace"
            + " WHERE m.enabled = true AND c.enabled = true ORDER BY m.id")
    List<WorkspaceLlmModel> findAllEnabledWithEnabledConnection();

    @Query("SELECT m.id FROM WorkspaceLlmModel m"
            + " WHERE m.connection.id = :connectionId AND m.workspace.id = :workspaceId ORDER BY m.id")
    List<Long> findIdsByConnectionIdAndWorkspaceId(
            @Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);

    /** Clears the stored tool-choice results of the connection's models: they came from its previous key. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE WorkspaceLlmModel m SET m.forcedToolChoice = NULL"
            + " WHERE m.connection.id = :connectionId AND m.workspace.id = :workspaceId")
    int clearForcedToolChoice(@Param("connectionId") Long connectionId, @Param("workspaceId") Long workspaceId);

    /** A workspace's own model that no finished tool-choice test has decided. */
    interface UntestedModel {
        Long getId();

        Long getWorkspaceId();

        Long getConnectionId();
    }

    @WorkspaceAgnostic("The tool-choice test at start finds every workspace's untested models; each runs in its own")
    @Query("SELECT m.id AS id, m.workspace.id AS workspaceId, c.id AS connectionId"
            + " FROM WorkspaceLlmModel m JOIN m.connection c"
            + " WHERE m.enabled = true AND c.enabled = true AND m.forcedToolChoice IS NULL"
            + " ORDER BY m.workspace.id, m.id")
    List<UntestedModel> findUntestedEnabled();
}
