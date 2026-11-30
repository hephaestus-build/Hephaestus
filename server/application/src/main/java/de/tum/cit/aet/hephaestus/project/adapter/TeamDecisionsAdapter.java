package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.DecisionState;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamDecisions;
import de.tum.cit.aet.hephaestus.project.TeamDecisionRepository;
import de.tum.cit.aet.hephaestus.project.TeamDecisionRepository.Current;
import de.tum.cit.aet.hephaestus.project.TeamDecisionState;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamDecisionsAdapter implements TeamDecisions {
    private final TeamDecisionRepository decisions;
    private final SubmittedVersions versions;

    @Override
    @Transactional(readOnly = true)
    public List<Head> current(long workspaceId, UUID teamId, long teamItemId) {
        var heads = decisions.findCurrentOfTeam(workspaceId, teamId);
        // A record names only its version: the submission module owns which item a version belongs to.
        var items = versions.itemsOf(
                workspaceId, heads.stream().map(Current::versionId).distinct().toList());
        return heads.stream()
                .filter(head -> Long.valueOf(teamItemId).equals(items.get(head.versionId())))
                .map(head -> new Head(
                        head.id(),
                        head.rootId(),
                        head.practiceId(),
                        head.problemIdentity(),
                        head.versionId(),
                        state(head.state()),
                        head.note(),
                        head.decidedAt()))
                .toList();
    }

    private static DecisionState state(TeamDecisionState state) {
        return switch (state) {
            case OPEN -> DecisionState.OPEN;
            case ACTED_ON -> DecisionState.ACTED_ON;
            case DISMISSED -> DecisionState.DISMISSED;
        };
    }
}
