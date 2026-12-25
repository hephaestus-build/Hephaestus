package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiReadiness;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAiRefusal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private final Removals removals;
    private final MemberAiPreferences preferences;
    private final RunModelRoutes routes;

    @Override
    public Optional<AiRefusalReason> conversationRefusal(long workspaceId, long accountId) {
        return admission.refusal(workspaceId, accountId).map(ConversationRefusal::reason);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ReviewAiRefusal> practiceReviewRefusal(long workspaceId, long accountId) {
        if (removals.removedAccounts(Set.of(accountId)).contains(accountId))
            return Optional.of(ReviewAiRefusal.PERSON_ERASED);
        var decision = preferences.forDeveloper(accountId);
        if (!decision.permitsAi()) return Optional.of(ReviewAiRefusal.NO_AI);
        var subject = List.<@Nullable Long>of(accountId);
        if (routes.routeForPeople(workspaceId, RunModelUse.PRACTICE_REVIEW, subject)
                .isPresent()) return Optional.empty();
        return Optional.of(
                decision.choice() == AiChoice.IN_HOUSE_ONLY
                                && routes.choiceExcludesEveryReadyModel(
                                        workspaceId, RunModelUse.PRACTICE_REVIEW, subject)
                        ? ReviewAiRefusal.IN_HOUSE_ONLY
                        : ReviewAiRefusal.UNAVAILABLE);
    }
}
