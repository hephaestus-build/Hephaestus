package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamDecisions;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The decisions on a team's submitted items, as the team mentor reads them through its own port. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorTeamDecisionsAdapter implements TeamDecisionReads {
    private final TeamDecisions decisions;

    @Override
    public List<Head> current(long workspaceId, UUID teamId, long teamItemId) {
        return decisions.current(workspaceId, teamId, teamItemId).stream()
                .map(head -> new Head(
                        head.id(),
                        head.rootId(),
                        head.practiceId(),
                        head.problemIdentity(),
                        head.versionId(),
                        State.valueOf(head.state().name()),
                        head.note(),
                        head.decidedAt()))
                .toList();
    }
}
