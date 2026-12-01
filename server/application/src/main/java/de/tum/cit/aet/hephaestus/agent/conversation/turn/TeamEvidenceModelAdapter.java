package de.tum.cit.aet.hephaestus.agent.conversation.turn;

import de.tum.cit.aet.hephaestus.agent.config.MemberAiRoutingAdapter;
import de.tum.cit.aet.hephaestus.agent.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamEvidenceModel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The account's conversation binding, as {@link ConversationAdmission} routes it, against the course's model. */
@Component
@RequiredArgsConstructor
class TeamEvidenceModelAdapter implements TeamEvidenceModel {
    private final MemberAiRoutingAdapter routing;

    @Override
    public boolean admitsNow(long workspaceId, long accountId) {
        return routing.binding(workspaceId, ModelPurpose.CONVERSATION, accountId)
                .filter(binding -> routing.isTeamModel(workspaceId, binding))
                .isPresent();
    }
}
