package de.tum.cit.aet.hephaestus.practices.advice;

import de.tum.cit.aet.hephaestus.practices.spi.RawObservationAccess;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** A project team's guidance revisions. */
@RawObservationAccess
public interface TeamAdviceRevisionRepository extends JpaRepository<TeamAdviceRevision, UUID> {

    Optional<TeamAdviceRevision> findByWorkspaceIdAndTeamIdAndId(long workspaceId, UUID teamId, UUID id);

    Optional<TeamAdviceRevision> findByWorkspaceIdAndAdviceIdAndNumber(long workspaceId, UUID adviceId, int number);
}
