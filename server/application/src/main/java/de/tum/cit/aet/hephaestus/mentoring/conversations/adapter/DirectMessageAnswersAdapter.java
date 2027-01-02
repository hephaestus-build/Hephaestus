package de.tum.cit.aet.hephaestus.mentoring.conversations.adapter;

import de.tum.cit.aet.hephaestus.context.connections.contract.DirectMessageAnswers;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.SwitchLevel;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.turn.ConversationRefusal;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DirectMessageAnswersAdapter implements DirectMessageAnswers {
    private final MentoringPermission permission;
    private final ConversationReadinessQuery readiness;
    private final ConversationAdmission admission;

    @Override
    public Optional<Unanswered> off(long workspaceId, long connectionId) {
        return permission.off(workspaceId, connectionId, Conversations.PRIVATE).map(SwitchLevel::unanswered);
    }

    @Override
    public Optional<Refusal> unavailable(long workspaceId) {
        return readiness.isReady(workspaceId)
                ? Optional.empty()
                : Optional.of(refusal(ConversationRefusal.UNAVAILABLE));
    }

    @Override
    public Optional<Refusal> refusal(long workspaceId, long accountId, @Nullable Long connectionId) {
        return admission.refusal(workspaceId, accountId, connectionId).map(DirectMessageAnswersAdapter::refusal);
    }

    private static Refusal refusal(ConversationRefusal refusal) {
        return new Refusal(refusal.reason(), refusal.userMessage());
    }
}
