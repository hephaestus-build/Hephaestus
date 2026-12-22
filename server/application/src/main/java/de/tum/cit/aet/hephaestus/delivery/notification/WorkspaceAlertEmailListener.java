package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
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
        // A workspace admin cannot resolve this problem in Hephaestus, so no email tells of it or of its end.
        if (event.change().problem() == Problem.WEBHOOK_AT_OTHER_ADDRESS) return;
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
                        "providerUrl",
                        providerUrl(change),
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

    private String description(IntegrationAttentionChangedEvent change, Tool tool) {
        String text = change.recovered()
                ? closed(change.problem(), tool)
                : hasEnded(change, tool) ? tool.ended() + tool.afterReconnect() : problem(change.problem(), tool);
        return text.formatted(tool.name());
    }

    /** The end of a connection also starts the erasure of its data. Until then, a refused token erases nothing. */
    private boolean hasEnded(IntegrationAttentionChangedEvent change, Tool tool) {
        return !tool.ended().isEmpty()
                && change.problem() == Problem.CREDENTIAL_REVOKED
                && connections.findByWorkspaceId(change.workspaceId()).stream()
                        .anyMatch(connection -> connection.id() == change.connectionId()
                                && connection.state() == IntegrationState.UNINSTALLED);
    }

    private static String problem(Problem problem, Tool tool) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING -> "Hephaestus has no new token for %s. Replace the token now.";
            case CREDENTIAL_REVOKED -> tool.refused();
            case PROVIDER_SUSPENDED ->
                "The workspace is suspended too, so nothing syncs and members cannot open it. First unsuspend the app in %s. If an admin also suspended the workspace, select Resume workspace in its settings afterwards.";
            case WEBHOOK_UNAVAILABLE ->
                "Hephaestus could not confirm a webhook in %s, so some changes may show only after a sync. Give the token the Owner role on the group, or the Maintainer role on its projects.";
            case WEBHOOK_AT_OTHER_ADDRESS ->
                throw new IllegalStateException("No email tells of a webhook at another address");
        };
    }

    // An alert closes when the provider answers, but also when an admin activates the connection again. So no text
    // claims that the provider confirmed the repair. It can also be the first email that someone gets.
    private static String closed(Problem problem, Tool tool) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING -> "This alert about the %s token is closed.";
            case CREDENTIAL_REVOKED -> "This alert about the connection to %s is closed." + tool.afterReconnect();
            case PROVIDER_SUSPENDED ->
                "If an admin also suspended the workspace, select Resume workspace in its settings.";
            case WEBHOOK_UNAVAILABLE ->
                "If %s still refuses a webhook for a project, changes in that project may show only after a sync.";
            case WEBHOOK_AT_OTHER_ADDRESS ->
                throw new IllegalStateException("No email tells of a webhook at another address");
        };
    }

    /** The page with the control that fixes the problem, below the workspace address. */
    private static String path(IntegrationAttentionChangedEvent change, Tool tool) {
        // A suspended app suspends the workspace, and a suspended workspace opens only its settings.
        return suspended(change) ? "/admin/settings" : "/admin/integrations" + tool.page();
    }

    /** Where someone unsuspends the app. Until then, Hephaestus refuses to resume the workspace. */
    private static String providerUrl(IntegrationAttentionChangedEvent change) {
        return suspended(change) ? "https://github.com/settings/installations" : "";
    }

    private static boolean suspended(IntegrationAttentionChangedEvent change) {
        return !change.recovered() && change.problem() == Problem.PROVIDER_SUSPENDED;
    }

    /**
     * @param refused what a refused credential stops, and what the admin does about it
     * @param ended what happened when the tool itself ended the connection, or empty if it cannot
     * @param afterReconnect what a new connection does not bring back after the old one ended, or empty
     */
    private record Tool(String name, String page, String refused, String ended, String afterReconnect) {
        private static final String REPLACE_TOKEN =
                "Nothing syncs from %s while it refuses the token. Replace the token.";
        private static final String CONNECT_AGAIN = "Hephaestus cannot use %s until you connect it again.";

        static Tool of(IntegrationKind kind) {
            return switch (kind) {
                case GITHUB -> new Tool("GitHub", "/scm", REPLACE_TOKEN, "", "");
                case GITLAB -> new Tool("GitLab", "/scm", REPLACE_TOKEN, "", "");
                case SLACK ->
                    new Tool(
                            "Slack",
                            "/slack",
                            "Slack refuses the token that Hephaestus uses. " + CONNECT_AGAIN,
                            // The data of an ended connection waits for the erasure date.
                            "Slack ended the access of the Hephaestus app, for example because someone removed the app. Hephaestus no longer uses the messages, channels and conversations that it stored from Slack for this workspace. It deletes them, and the practice results and feedback that came from them, on the date that Administration → Integrations → Slack shows. To keep them, connect the same Slack workspace before that date. "
                                    + CONNECT_AGAIN,
                            " If Hephaestus had already deleted the Slack data, add each channel that you want again, then select Activate monitoring in its menu.");
                case OUTLINE ->
                    new Tool(
                            "Outline",
                            "/outline",
                            "Outline refuses the API key that Hephaestus uses, for example because the key was deleted or has expired, or because Outline suspended its owner. Replace the key.",
                            "",
                            "");
                case FIGMA -> new Tool("Figma", "", CONNECT_AGAIN, "", "");
            };
        }
    }
}
