package de.tum.cit.aet.hephaestus.ai.models;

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

@WorkspaceAgnostic("Instance LLM model catalog is global (app_admin-owned), not tenant-scoped.")
@Transactional(readOnly = true)
public interface LlmModelRepository extends JpaRepository<LlmModel, Long> {
    Optional<LlmModel> findByConnectionIdAndSlug(Long connectionId, String slug);

    boolean existsByConnectionIdAndUpstreamModelId(Long connectionId, String upstreamModelId);

    boolean existsByConnectionId(Long connectionId);

    /** Scalar selection bypasses a model already cached by a claim transaction. */
    @Query("SELECT m.callPoolId FROM LlmModel m WHERE m.id = :id AND m.connection.id = :connectionId")
    Optional<Long> findCallPoolId(@Param("id") Long id, @Param("connectionId") Long connectionId);

    @Query("SELECT m.connection.slug FROM LlmModel m WHERE m.id = :id")
    Optional<String> findConnectionSlug(@Param("id") long id);

    @Query("SELECT m FROM LlmModel m JOIN FETCH m.connection ORDER BY m.id")
    List<LlmModel> findAllWithConnection();

    /**
     * {@code connection} is fetched eagerly because callers map the entity to a DTO after the
     * transaction closes and OSIV is off.
     */
    @Query("SELECT m FROM LlmModel m JOIN FETCH m.connection WHERE m.id = :id")
    Optional<LlmModel> findByIdWithConnection(@Param("id") Long id);

    /** Serializes activation and repricing so an enabled model can never end a race unpriced. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM LlmModel m JOIN FETCH m.connection WHERE m.id = :id")
    Optional<LlmModel> findByIdForUpdate(@Param("id") Long id);

    /**
     * The models of the instance that the workspace may use. {@code llm_model} is a table of the instance; the grants
     * are rows of the workspace, which the caller binds.
     */
    @Query("SELECT m FROM LlmModel m JOIN FETCH m.connection c " + "WHERE m.enabled = true AND c.enabled = true "
            + "AND (m.visibility = de.tum.cit.aet.hephaestus.ai.models.ModelVisibility.PUBLIC "
            + "OR EXISTS (SELECT 1 FROM LlmModelWorkspaceGrant g "
            + "WHERE g.id.modelId = m.id AND g.id.workspaceId = :workspaceId)) "
            + "ORDER BY m.id")
    List<LlmModel> findVisibleEnabledModels(@Param("workspaceId") Long workspaceId);

    /** The model, if the instance shares it with every workspace or with this one. */
    @Query("SELECT m FROM LlmModel m WHERE m.id = :id "
            + "AND (m.visibility = de.tum.cit.aet.hephaestus.ai.models.ModelVisibility.PUBLIC "
            + "OR EXISTS (SELECT 1 FROM LlmModelWorkspaceGrant g "
            + "WHERE g.id.modelId = m.id AND g.id.workspaceId = :workspaceId))")
    Optional<LlmModel> findVisibleById(@Param("id") Long id, @Param("workspaceId") Long workspaceId);

    /** Sets only the discovered limits: an admin's columns are not part of the statement. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE LlmModel m SET m.discoveredContextWindow = :contextWindow,"
            + " m.discoveredMaxOutputTokens = :maxOutputTokens"
            + " WHERE m.connection.id = :connectionId AND m.upstreamModelId = :upstreamModelId")
    int recordDiscoveredLimits(
            @Param("connectionId") Long connectionId,
            @Param("upstreamModelId") String upstreamModelId,
            @Param("contextWindow") @Nullable Integer contextWindow,
            @Param("maxOutputTokens") @Nullable Integer maxOutputTokens);

    @Query("SELECT m.upstreamModelId FROM LlmModel m WHERE m.connection.id = :connectionId")
    List<String> findUpstreamModelIdsByConnectionId(@Param("connectionId") Long connectionId);

    @Query("SELECT m.id FROM LlmModel m WHERE m.connection.id = :connectionId ORDER BY m.id")
    List<Long> findIdsByConnectionId(@Param("connectionId") Long connectionId);
}
