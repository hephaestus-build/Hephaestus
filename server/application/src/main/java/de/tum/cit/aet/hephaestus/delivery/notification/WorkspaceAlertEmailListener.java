package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailKind;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailMessage;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailNotice;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailUnsubscribeLinks;
import de.tum.cit.aet.hephaestus.delivery.notification.email.Emails;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceAlertEmailListener implements EmailNotice<WorkspaceAlertEmailRequested> {
    static final Duration EXPIRES_AFTER = Duration.ofHours(24);

    private final IntegrationAttentionService attention;
    private final AccountMembershipQuery memberships;
    private final AccountContactQuery contacts;
    private final NotificationSubscriptionService subscriptions;
    private final EmailRenderer renderer;
    private final Emails emails;
    private final EmailUnsubscribeLinks unsubscribeLinks;
    private final Clock clock;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(WorkspaceAlertEmailRequested event) {
        subscriptions.prepareWorkspaceAlerts(event.accountId());
        emails.enqueue(this, event);
    }

    @Override
    public EmailKind kind() {
        return EmailKind.WORKSPACE_ALERT;
    }

    @Override
    public Class<WorkspaceAlertEmailRequested> eventType() {
        return WorkspaceAlertEmailRequested.class;
    }

    @Override
    public Address address(WorkspaceAlertEmailRequested event) {
        var change = event.change();
        return new Address(
                change.connectionId() + ":" + change.revision() + ":" + event.accountId(),
                event.accountId(),
                change.workspaceId(),
                change.occurredAt().plus(EXPIRES_AFTER));
    }

    @Override
    public Prepared prepare(WorkspaceAlertEmailRequested event) {
        var change = event.change();
        if (!clock.instant().isBefore(change.occurredAt().plus(EXPIRES_AFTER)) || !attention.isCurrent(change)) {
            return Prepared.withhold(Outcome.EXPIRED);
        }
        var token = subscriptions.unsubscribeToken(
                event.accountId(), NotificationSubscriptionKind.WORKSPACE_ALERTS, change.occurredAt());
        if (token.isEmpty()) {
            return Prepared.withhold(Outcome.UNSUBSCRIBED);
        }
        var recipient = contacts.activeVerifiedPrimaryEmail(event.accountId());
        var workspace = memberships.membershipsForAccount(event.accountId()).stream()
                .filter(membership -> membership.workspaceId() == change.workspaceId())
                .filter(membership -> membership.role() == Role.ADMIN || membership.role() == Role.OWNER)
                .findFirst();
        if (recipient.isEmpty() || workspace.isEmpty()) {
            return Prepared.withhold(Outcome.NO_RECIPIENT);
        }
        String description = change.recovered()
                ? "The integration is connected again."
                : switch (change.problem()) {
                    case CREDENTIAL_EXPIRING ->
                        "The GitLab token expires soon and Hephaestus could not rotate it. Replace it in workspace settings before it expires.";
                    case CREDENTIAL_REVOKED ->
                        "The provider revoked this integration’s credentials. Reconnect it in workspace settings.";
                    case PROVIDER_SUSPENDED ->
                        "The provider suspended this integration. Restore it at the provider to start the sync again.";
                    case WEBHOOK_UNAVAILABLE ->
                        "GitLab accepted no webhook from Hephaestus, so changes show only after each scheduled sync. Give the token the Owner role on the group, or the Maintainer role on its projects.";
                };
        if (!emails.configured()) {
            return Prepared.withhold(Outcome.NOT_CONFIGURED);
        }
        var rendered = renderer.render(
                EmailKind.WORKSPACE_ALERT,
                Map.of(
                        "integration",
                        switch (change.kind()) {
                            case GITHUB -> "GitHub";
                            case GITLAB -> "GitLab";
                            case SLACK -> "Slack";
                            case OUTLINE -> "Outline";
                            case FIGMA -> "Figma";
                        },
                        "description",
                        description,
                        "workspaceSlug",
                        workspace.get().workspaceSlug(),
                        "workspaceName",
                        workspace.get().workspaceName(),
                        "unsubscribeUrl",
                        unsubscribeLinks.confirmationUrl(token.get())));
        return Prepared.send(new EmailMessage(
                EmailKind.WORKSPACE_ALERT,
                recipient.get(),
                rendered.subject(),
                rendered.text(),
                rendered.html(),
                unsubscribeLinks.url(token.get())));
    }
}
