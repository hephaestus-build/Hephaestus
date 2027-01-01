package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The organization’s personal model assignment, one row for each tier. */
@WorkspaceAgnostic("Personal conversations have no workspace; the organization assigns one model for each tier")
@Transactional(readOnly = true)
public interface PersonalModelAssignmentRepository
        extends JpaRepository<PersonalModelAssignment, PersonalModelAssignment.Key> {
    /** Every assigned tier with its model and the model's connection, which admission reads. */
    @Query("SELECT a FROM PersonalModelAssignment a JOIN FETCH a.model m JOIN FETCH m.connection")
    List<PersonalModelAssignment> findAllWithModel();

    /** Whether personal conversations run on the model, so it cannot be deleted. */
    boolean existsByModelId(Long modelId);

    /** The model that a tier's slot names now. A grant reads it under the settings row, which every slot edit locks. */
    @Query(
            value =
                    "SELECT llm_model_id FROM personal_model_assignment WHERE organization_id = current_organization() AND tier = :tier",
            nativeQuery = true)
    Optional<Long> slotModel(@Param("tier") String tier);

    /**
     * Holds a model and its connection {@code FOR SHARE} until the transaction ends, so an edit, a disable or a price
     * change of either waits for the grant, or the grant waits for it. Empty when the model is gone or left that
     * connection.
     */
    @Query(
            value = "SELECT m.id FROM llm_model m JOIN llm_connection c ON c.id = m.connection_id"
                    + " WHERE m.id = :model AND c.id = :connection AND m.visibility = 'PUBLIC' FOR SHARE OF m, c",
            nativeQuery = true)
    Optional<Long> shareModelAndConnection(@Param("model") long model, @Param("connection") long connection);
}
