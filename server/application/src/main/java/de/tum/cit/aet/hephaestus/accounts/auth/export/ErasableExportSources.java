package de.tum.cit.aet.hephaestus.accounts.auth.export;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountCapturedWorkExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMentoringPlanExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPrivateReviewExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The sources of an export that an erasure, an expiry or another person's act can remove. The worker reads them under
 * the owner's export fence.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ErasableExportSources {
    private final AccountConversationExport conversations;
    private final AccountTeamMessageExport teamMessages;
    private final AccountFeedbackExport feedback;
    private final AccountPersonalGoalExport goals;
    private final AccountPersonalContextExport personalContext;
    private final AccountCapturedWorkExport capturedWork;
    private final AccountPrivateReviewExport privateReviews;
    private final AccountMentoringPlanExport mentoringPlans;

    ExportBundle addTo(ExportBundle bundle, long accountId) {
        return bundle.withErasableSources(new ExportBundle.ErasableSources(
                conversations.messages(accountId),
                teamMessages.messages(accountId),
                feedback.received(accountId),
                feedback.responses(accountId),
                goals.words(accountId),
                personalContext.grants(accountId),
                capturedWork.versions(accountId),
                privateReviews.observations(accountId),
                mentoringPlans.milestones(accountId)));
    }
}
