package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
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
    private final NotificationSubscriptionService subscriptions;
    private final ApplicationEventPublisher events;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(ConnectionProblemChangedEvent event) {
        if (!WorkspaceAlertEmailListener.announces(event.problem())) return;
        for (long accountId : memberships.administratorAccountIds(event.workspaceId())) {
            if (subscriptions.isEnabled(accountId, NotificationSubscriptionKind.WORKSPACE_ALERTS)) {
                events.publishEvent(new WorkspaceAlertEmailRequested(event, accountId));
            }
        }
    }
}
