package de.tum.cit.aet.hephaestus.mentor.advice;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Historical sources of team feedback. */
public interface TeamAdviceRepository extends Repository<TeamAdvice, UUID> {

    Optional<TeamAdvice> findByIdAndWorkspaceIdAndTeamId(UUID id, long workspaceId, UUID teamId);
}
