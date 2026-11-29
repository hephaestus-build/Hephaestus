package de.tum.cit.aet.hephaestus.practices.advice;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** A project team's guidance entries. Nothing writes them yet. */
public interface TeamAdviceRepository extends JpaRepository<TeamAdvice, UUID> {

    Optional<TeamAdvice> findByWorkspaceIdAndTeamIdAndPracticeId(long workspaceId, UUID teamId, long practiceId);

    Optional<TeamAdvice> findByIdAndWorkspaceIdAndTeamId(UUID id, long workspaceId, UUID teamId);

    List<TeamAdvice> findByWorkspaceIdAndTeamIdOrderByPracticeIdAsc(long workspaceId, UUID teamId);
}
