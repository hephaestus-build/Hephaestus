package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Access to the per-purpose {@link WorkspaceModelAssignment}s of a workspace. */
@Transactional(readOnly = true)
public interface WorkspaceModelAssignmentRepository extends JpaRepository<WorkspaceModelAssignment, Long> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM WorkspaceModelAssignment b WHERE b.workspaceId = :workspaceId")
    int deleteAllByWorkspaceId(@Param("workspaceId") Long workspaceId);

    List<WorkspaceModelAssignment> findByWorkspaceId(Long workspaceId);

    /**
     * Every binding of a workspace with its model → connection graph fetched, so a caller can resolve
     * readiness after the loading transaction has closed instead of hitting a lazy-init failure.
     */
    @Query("SELECT b FROM WorkspaceModelAssignment b "
            + "LEFT JOIN FETCH b.instanceModel im LEFT JOIN FETCH im.connection "
            + "LEFT JOIN FETCH b.workspaceModel wm LEFT JOIN FETCH wm.connection "
            + "WHERE b.workspaceId = :workspaceId")
    List<WorkspaceModelAssignment> findByWorkspaceIdWithModels(@Param("workspaceId") Long workspaceId);

    /** Every slot of one purpose, model graph fetched, for the router to pick within a ceiling. */
    @Query("SELECT b FROM WorkspaceModelAssignment b LEFT JOIN FETCH b.instanceModel im LEFT JOIN FETCH im.connection "
            + "LEFT JOIN FETCH b.workspaceModel wm LEFT JOIN FETCH wm.connection "
            + "WHERE b.workspaceId = :workspaceId AND b.purpose = :purpose")
    List<WorkspaceModelAssignment> findByWorkspaceIdAndPurpose(Long workspaceId, ModelPurpose purpose);

    @Query("SELECT b FROM WorkspaceModelAssignment b LEFT JOIN FETCH b.instanceModel im LEFT JOIN FETCH im.connection "
            + "LEFT JOIN FETCH b.workspaceModel wm LEFT JOIN FETCH wm.connection "
            + "WHERE b.workspaceId = :workspaceId AND b.purpose = :purpose AND b.dataHandlingTier = :tier")
    Optional<WorkspaceModelAssignment> findByWorkspaceIdAndPurposeAndDataHandlingTier(
            Long workspaceId, ModelPurpose purpose, DataHandlingTier tier);

    @Query("SELECT b FROM WorkspaceModelAssignment b WHERE b.workspaceId = :workspaceId AND b.id = :id")
    Optional<WorkspaceModelAssignment> findByWorkspaceIdAndId(Long workspaceId, Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM WorkspaceModelAssignment b WHERE b.workspaceId = :workspaceId AND b.id = :id")
    Optional<WorkspaceModelAssignment> findByWorkspaceIdAndIdForUpdate(Long workspaceId, Long id);

    @WorkspaceAgnostic("Instance-admin delete guard: a catalog model is in use if ANY workspace binds it")
    boolean existsByInstanceModelId(Long instanceModelId);

    boolean existsByWorkspaceModelIdAndWorkspaceId(Long workspaceModelId, Long workspaceId);

    /**
     * An enabled model that an enabled assignment of a purpose runs on, and whose tool-choice test has not passed. Only
     * the assignments of the given workspaces count: the active team workspaces, whose models the start pass tests.
     */
    interface UnforcedModel {
        Long getId();

        @Nullable
        Boolean getForcedToolChoice();

        LlmApiProtocol getApiProtocol();
    }

    @WorkspaceAgnostic("The tool-choice gauge counts the review models of every workspace; it names none")
    @Query("SELECT DISTINCT m.id AS id, m.forcedToolChoice AS forcedToolChoice, c.apiProtocol AS apiProtocol"
            + " FROM WorkspaceModelAssignment b JOIN b.instanceModel m JOIN m.connection c"
            + " WHERE b.enabled = true AND b.purpose = :purpose AND m.enabled = true AND c.enabled = true"
            + " AND b.workspaceId IN :workspaceIds"
            + " AND (m.forcedToolChoice IS NULL OR m.forcedToolChoice = false)")
    List<UnforcedModel> findUnforcedInstanceModels(
            @Param("purpose") ModelPurpose purpose, @Param("workspaceIds") Collection<Long> workspaceIds);

    @WorkspaceAgnostic("The tool-choice gauge counts the review models of every workspace; it names none")
    @Query("SELECT DISTINCT m.id AS id, m.forcedToolChoice AS forcedToolChoice, c.apiProtocol AS apiProtocol"
            + " FROM WorkspaceModelAssignment b JOIN b.workspaceModel m JOIN m.connection c"
            + " WHERE b.enabled = true AND b.purpose = :purpose AND m.enabled = true AND c.enabled = true"
            + " AND b.workspaceId IN :workspaceIds"
            + " AND (m.forcedToolChoice IS NULL OR m.forcedToolChoice = false)")
    List<UnforcedModel> findUnforcedWorkspaceModels(
            @Param("purpose") ModelPurpose purpose, @Param("workspaceIds") Collection<Long> workspaceIds);
}
