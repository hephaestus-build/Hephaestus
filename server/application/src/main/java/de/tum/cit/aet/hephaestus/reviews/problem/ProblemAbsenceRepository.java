package de.tum.cit.aet.hephaestus.reviews.problem;

import de.tum.cit.aet.hephaestus.reviews.model.ProblemAbsence;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.modulith.NamedInterface;

@RawObservationAccess
@NamedInterface(name = "problem", propagate = false)
public interface ProblemAbsenceRepository extends JpaRepository<ProblemAbsence, ProblemAbsence.Key> {
    List<ProblemAbsence> findByWorkspaceIdAndResultId(long workspaceId, UUID resultId);
}
