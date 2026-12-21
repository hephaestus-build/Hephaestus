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
                        change.problem().name() + (change.recovered() ? ".RECOVERED" : ""),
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
        String text = change.recovered() ? recovery(change.problem()) : problem(change.problem(), tool);
        return text.formatted(tool.name());
    }

    private static String problem(Problem problem, Tool tool) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING ->
                "Hephaestus did not get a new token from %s. Replace the token before it expires.";
            case CREDENTIAL_REVOKED -> tool.refused();
            case PROVIDER_SUSPENDED ->
                "The workspace is suspended too, so nothing syncs and members cannot open it. Unsuspend the app in %s at https://github.com/settings/installations. If an admin also suspended the workspace, select Resume workspace in its settings afterwards.";
            case WEBHOOK_UNAVAILABLE ->
                "%s accepted no webhook from Hephaestus, so changes show only after a sync. Give the token the Owner role on the group, or the Maintainer role on its projects.";
        };
    }

    // A recovery can be the first email that someone gets, so no text refers to an earlier one.
    private static String recovery(Problem problem) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING -> "The token of this %s connection does not expire soon.";
            case CREDENTIAL_REVOKED -> "Hephaestus can use %s again.";
            case PROVIDER_SUSPENDED ->
                "The app is active in %s. If an admin also suspended the workspace, select Resume workspace in its settings.";
            case WEBHOOK_UNAVAILABLE ->
                "%s accepts a webhook from Hephaestus. If it still refuses one for a project, changes in that project show after a sync.";
        };
    }

    /** The page with the control that fixes the problem, below the workspace address. */
    private static String path(IntegrationAttentionChangedEvent change, Tool tool) {
        // A suspended app suspends the workspace, and a suspended workspace opens only its settings.
        return !change.recovered() && change.problem() == Problem.PROVIDER_SUSPENDED
                ? "/admin/settings"
                : "/admin/integrations" + tool.page();
    }

    /** {@code refused} says what a refused credential stops, and what the admin does about it. */
    private record Tool(String name, String page, String refused) {
        private static final String REPLACE_TOKEN = "Nothing syncs while %s refuses the token. Replace the token.";
        private static final String CONNECT_AGAIN = "Hephaestus cannot use %s until you connect it again.";

        static Tool of(IntegrationKind kind) {
            return switch (kind) {
                case GITHUB -> new Tool("GitHub", "/scm", REPLACE_TOKEN);
                case GITLAB -> new Tool("GitLab", "/scm", REPLACE_TOKEN);
                case SLACK ->
                    new Tool(
                            "Slack",
                            "/slack",
                            "Hephaestus cannot use %s until you connect it again. Then add its channels again.");
                case OUTLINE -> new Tool("Outline", "/outline", CONNECT_AGAIN);
                case FIGMA -> new Tool("Figma", "", CONNECT_AGAIN);
            };
        }
    }
}
