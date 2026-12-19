package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Permits the team work of a workspace that has the team mentor on (ADR 0165, the course rule). */
@Service
@RequiredArgsConstructor
class TeamMentorAiPermission implements TeamAiPermission {
    private final WorkspaceRepository workspaces;

    // Read at each question, so an admin who turns the team mentor off stops the next claim, seal and model call.
    @Override
    public boolean permitsTeamWork(long workspaceId) {
        return workspaces.findTeamMentorEnabled(workspaceId).orElse(false);
    }
}
