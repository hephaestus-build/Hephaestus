package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamEvidenceModel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The account's conversation route, as {@link ConversationAdmission} routes it, against the course's model. */
@Component
@RequiredArgsConstructor
class TeamEvidenceModelAdapter implements TeamEvidenceModel {
    private final RunModelRoutes routes;

    @Override
    public boolean admitsNow(long workspaceId, long accountId) {
        return routes.route(workspaceId, RunModelUse.CONVERSATION, accountId)
                .filter(route -> routes.isTeamModel(workspaceId, route.target()))
                .isPresent();
    }
}
