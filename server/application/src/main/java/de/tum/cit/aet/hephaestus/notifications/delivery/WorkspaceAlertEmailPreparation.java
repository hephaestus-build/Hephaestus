package de.tum.cit.aet.hephaestus.notifications.delivery;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceAlertEmailPreparation {
    private final AccountMembershipQuery memberships;
    private final ApplicationEventPublisher events;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ConnectionProblemChangedEvent event) {
        if (!WorkspaceAlertEmailListener.announces(event.problem())) return;
        for (long accountId : memberships.administratorAccountIds(event.workspaceId())) {
            // Each listener binds its own account before it checks the subscription.
            events.publishEvent(new WorkspaceAlertEmailRequested(event, accountId));
        }
    }
}
