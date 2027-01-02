package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionNotMet;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wakes the personal session of a person when recurring feedback is due for them. The session asks again what is due,
 * so a second wake writes nothing twice.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RecurringProblems {
    private final RecurringFeedbackTexts texts;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void found(CriterionNotMet event) {
        OrganizationJobs.workspace(event.workspaceId()).run(() -> {
            if (!canBeDue(event)) return;
            transactions.executeWithoutResult(_ -> events.publishEvent(
                    new SessionWoken(event.workspaceId(), Sessions.personal(event.workspaceId(), event.accountId()))));
        });
    }

    private boolean canBeDue(CriterionNotMet event) {
        try {
            return !texts.due(event.workspaceId(), event.accountId()).isEmpty();
        } catch (ItemCaptureException | InvalidInputException unreadable) {
            // One unreadable piece of work says nothing about the rest. The session asks again what is due.
            return true;
        }
    }
}
