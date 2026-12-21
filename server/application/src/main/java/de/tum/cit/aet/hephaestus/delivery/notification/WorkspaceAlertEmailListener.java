package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.events.IntegrationAttentionChangedEvent.Problem;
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

    private final IntegrationAttentionService attention;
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
        if (!emails.configured()) {
            return Prepared.withhold(Outcome.NOT_CONFIGURED);
        }
        var tool = Tool.of(change.kind());
        var rendered = renderer.render(
                EmailKind.WORKSPACE_ALERT,
                Map.of(
                        "alert",
                        change.recovered() ? "RECOVERED" : change.problem().name(),
                        "integration",
                        tool.name(),
                        "description",
                        description(change, tool),
                        "path",
                        path(change, tool),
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

    private static String description(IntegrationAttentionChangedEvent change, Tool tool) {
        if (change.recovered()) {
            return "Hephaestus told you about a problem with this connection. It is fixed.";
        }
        return switch (change.problem()) {
            case CREDENTIAL_EXPIRING -> "Hephaestus could not rotate the token. Replace it before it expires.";
            case CREDENTIAL_REVOKED -> "Hephaestus cannot use %s until you %s.".formatted(tool.name(), tool.repair());
            case PROVIDER_SUSPENDED ->
                "The workspace is suspended too, so nothing syncs and members cannot open it. Unsuspend the app in %s to start it again."
                        .formatted(tool.name());
            case WEBHOOK_UNAVAILABLE ->
                "%s accepted no webhook from Hephaestus, so changes show only after each scheduled sync. Give the token the Owner role on the group, or the Maintainer role on its projects."
                        .formatted(tool.name());
        };
    }

    /** The page with the control that fixes the problem, below the workspace address. */
    private static String path(IntegrationAttentionChangedEvent change, Tool tool) {
        // A suspended app suspends the workspace, and a suspended workspace opens only its settings.
        return !change.recovered() && change.problem() == Problem.PROVIDER_SUSPENDED
                ? "/admin/settings"
                : "/admin/integrations" + tool.page();
    }

    private record Tool(String name, String page, String repair) {
        static Tool of(IntegrationKind kind) {
            return switch (kind) {
                case GITHUB -> new Tool("GitHub", "/scm", "replace the token");
                case GITLAB -> new Tool("GitLab", "/scm", "replace the token");
                case SLACK -> new Tool("Slack", "/slack", "connect it again");
                case OUTLINE -> new Tool("Outline", "/outline", "connect it again");
                case FIGMA -> new Tool("Figma", "", "connect it again");
            };
        }
    }
}
