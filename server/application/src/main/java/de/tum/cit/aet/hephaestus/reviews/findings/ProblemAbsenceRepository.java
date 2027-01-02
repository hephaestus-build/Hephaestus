package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.findings.model.ProblemAbsence;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Transactional;

@RawCheckAccess
@NamedInterface(name = "problem", propagate = false)
@Transactional(readOnly = true)
public interface ProblemAbsenceRepository extends JpaRepository<ProblemAbsence, ProblemAbsence.Key> {
    List<ProblemAbsence> findByWorkspaceIdAndCheckId(long workspaceId, UUID checkId);
}
