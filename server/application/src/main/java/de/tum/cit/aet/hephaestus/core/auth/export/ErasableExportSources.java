package de.tum.cit.aet.hephaestus.core.auth.export;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The sources of an export that another person's act can erase. The worker reads them under the owner's export fence. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ErasableExportSources {
    private final AccountConversationExport conversations;
    private final AccountTeamMessageExport teamMessages;
    private final AccountFeedbackExport feedback;
    private final AccountPersonalGoalExport goals;
    private final AccountPersonalContextExport personalContext;

    ExportBundle addTo(ExportBundle bundle, long accountId) {
        return bundle.withErasableSources(
                conversations.messages(accountId),
                teamMessages.messages(accountId),
                new ExportBundle.ErasableFeedback(
                        feedback.received(accountId), feedback.responses(accountId), feedback.flags(accountId)),
                goals.words(accountId),
                personalContext.grants(accountId));
    }
}
