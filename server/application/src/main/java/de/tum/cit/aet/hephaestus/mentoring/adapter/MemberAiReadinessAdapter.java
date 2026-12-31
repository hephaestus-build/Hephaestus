package de.tum.cit.aet.hephaestus.mentoring.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiReadiness;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class MemberAiReadinessAdapter implements MemberAiReadiness {

    private final ConversationAdmission admission;

    @Override
    public Optional<AiRefusalReason> conversationRefusal(long workspaceId, long accountId) {
        return admission.refusal(workspaceId, accountId).map(ConversationRefusal::reason);
    }
}
