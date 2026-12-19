package de.tum.cit.aet.hephaestus.mentor.agent.adapter;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiReadiness;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admission rules for one member: Hephaestus's, which each question passes, and review admission's for a review whose
 * only subject is the member ({@code ReviewMemberAiPolicy}).
 */
@Component
@RequiredArgsConstructor
class MemberAiReadinessAdapter implements MemberAiReadiness {

    private final ConversationAdmission admission;
    private final PersonProcessingSuppression suppression;
    private final MemberAiPreferences preferences;
    private final RunModelRoutes routes;

    @Override
    public Optional<AiRefusalReason> conversationRefusal(long workspaceId, long accountId) {
        return admission.refusal(workspaceId, accountId).map(ConversationRefusal::reason);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AiRefusalReason> practiceReviewRefusal(long workspaceId, long accountId) {
        if (suppression.isAccountSuppressed(accountId)) return Optional.of(AiRefusalReason.PERSON_ERASED);
        if (!preferences.forDeveloper(accountId).permitsAi()) return Optional.of(AiRefusalReason.NO_AI);
        if (routes.routeForPeople(workspaceId, RunModelUse.PRACTICE_REVIEW, List.<@Nullable Long>of(accountId))
                .isEmpty()) return Optional.of(AiRefusalReason.UNAVAILABLE);
        return Optional.empty();
    }
}
