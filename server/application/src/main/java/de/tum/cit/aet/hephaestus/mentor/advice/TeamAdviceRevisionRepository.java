package de.tum.cit.aet.hephaestus.mentor.advice;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** A project team's guidance revisions. */
@RawObservationAccess
public interface TeamAdviceRevisionRepository extends Repository<TeamAdviceRevision, UUID> {

    Optional<TeamAdviceRevision> findByWorkspaceIdAndTeamIdAndId(long workspaceId, UUID teamId, UUID id);
}
