package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MemberReviewAiReadiness {
    private final Removals removals;
    private final MemberAiPreferences preferences;
    private final RunModelRoutes routes;

    /**
     * The member AI rule that review admission applies to a review whose only subject is the account. It does not
     * judge the reviewed work, its source or any other subject of the review.
     *
     * @return empty when a model may review the account's work now
     */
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
