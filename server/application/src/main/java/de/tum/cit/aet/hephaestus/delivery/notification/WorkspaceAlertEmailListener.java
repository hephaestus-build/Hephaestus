package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailKind;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailMessage;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailNotice;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailUnsubscribeLinks;
import de.tum.cit.aet.hephaestus.delivery.notification.email.Emails;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceAlertEmailListener implements EmailNotice<WorkspaceAlertEmailRequested> {
    static final Duration EXPIRES_AFTER = Duration.ofHours(24);

    private static final String RECONNECT =
            "The provider revoked this integration’s credentials. Reconnect it in workspace settings.";

    private static final String SLACK_REFUSED =
            "Slack no longer accepts the access that Hephaestus has. Connect Slack again under Administration → Integrations.";

    private static final String OUTLINE_REFUSED =
            "Outline no longer accepts the API key that Hephaestus uses. The key was deleted or has expired, or Outline suspended its owner. Replace the key under Administration → Integrations.";

    // The data is erased when the connection ends.
    private static final String REMOVED_AND_ERASED =
            "Someone removed the Hephaestus app in Slack, or Slack revoked its access. Hephaestus deleted the messages, channels and conversations that it stored from Slack for this workspace, and the practice results and feedback that came from them. To use Slack again, connect it under Administration → Integrations.";

    private record Tool(String name, String credentialRevoked) {}

    private final IntegrationAttention attention;
    private final ConnectionQueries connections;
    private final AccountMembershipQuery memberships;
    private final AccountContactQuery contacts;
    private final NotificationSubscriptionService subscriptions;
    private final EmailRenderer renderer;
    private final Emails emails;
    private final EmailUnsubscribeLinks unsubscribeLinks;
    private final Clock clock;

    // Keep the account lock until the outbox write commits, so erasure sees both rows.
    @ApplicationModuleListener
    public void on(WorkspaceAlertEmailRequested event) {
        if (!subscriptions.prepareWorkspaceAlerts(event.accountId())) return;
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
        Tool tool = switch (change.kind()) {
            case GITHUB -> new Tool("GitHub", RECONNECT);
            case GITLAB -> new Tool("GitLab", RECONNECT);
            case SLACK -> new Tool("Slack", hasEnded(change) ? REMOVED_AND_ERASED : SLACK_REFUSED);
            case OUTLINE -> new Tool("Outline", OUTLINE_REFUSED);
            case FIGMA -> new Tool("Figma", RECONNECT);
        };
        String description = change.recovered()
                ? "The integration is connected again."
                : switch (change.problem()) {
                    case CREDENTIAL_EXPIRING ->
                        "The GitLab token expires soon and Hephaestus could not rotate it. Replace it in workspace settings before it expires.";
                    case CREDENTIAL_REVOKED -> tool.credentialRevoked();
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
                        tool.name(),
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

    private boolean hasEnded(IntegrationAttentionChangedEvent change) {
        return connections.findByWorkspaceId(change.workspaceId()).stream()
                .anyMatch(connection ->
                        connection.id() == change.connectionId() && connection.state() == IntegrationState.UNINSTALLED);
    }
}
