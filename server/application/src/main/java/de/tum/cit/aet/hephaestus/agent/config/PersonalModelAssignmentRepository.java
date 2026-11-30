package de.tum.cit.aet.hephaestus.agent.config;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** The instance's personal model assignment, one row for each tier. */
@WorkspaceAgnostic("Personal conversations have no workspace; the instance assigns one model for each tier")
interface PersonalModelAssignmentRepository extends JpaRepository<PersonalModelAssignment, DataHandlingTier> {
    /** Every assigned tier with its model and the model's connection, which admission reads. */
    @Query("SELECT a FROM PersonalModelAssignment a JOIN FETCH a.model m JOIN FETCH m.connection")
    List<PersonalModelAssignment> findAllWithModel();
}
