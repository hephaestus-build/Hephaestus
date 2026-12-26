package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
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

    private final ConnectionProblemQuery problems;
    private final ConnectionQueries connections;
    private final ConnectionQueries.Removed removed;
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
        if (!clock.instant().isBefore(change.occurredAt().plus(EXPIRES_AFTER)) || !problems.isCurrent(change)) {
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
        var action = problems.findAction(change).orElse(null);
        if (action == null) {
            return Prepared.withhold(Outcome.EXPIRED);
        }
        var tool = Tool.of(change.kind());
        boolean ended = hasEnded(change, tool);
        var rendered = renderer.render(
                EmailKind.WORKSPACE_ALERT,
                Map.of(
                        "alert",
                        subject(change, tool, ended) + (change.recovered() ? ".RECOVERED" : ""),
                        "integration",
                        tool.name(),
                        "description",
                        description(change, action, tool, ended),
                        "path",
                        path(change, action, tool),
                        "providerUrl",
                        providerUrl(change, action),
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

    /**
     * A tool that can end the connection says so when it does. Until then, its answer about the token can be unknown, so
     * the subject claims no refusal.
     */
    private static String subject(ConnectionProblemChangedEvent change, Tool tool, boolean ended) {
        boolean unconfirmed =
                !ended && !tool.ended().isEmpty() && change.problem() == ConnectionProblemType.CREDENTIAL_REFUSED;
        return unconfirmed ? "CREDENTIAL_UNCONFIRMED" : change.problem().name();
    }

    private String description(
            ConnectionProblemChangedEvent change, ConnectionProblemAction action, Tool tool, boolean ended) {
        String text;
        if (change.recovered()) text = closed(change.problem(), tool);
        else if (!ended) text = problem(change.problem(), tool) + " " + repair(action, tool);
        else text = keepsData(change) ? tool.ended() + tool.afterReconnect() : tool.erased();
        return text.formatted(tool.name());
    }

    /**
     * A tool that can end the connection itself has words for it. That end also starts the erasure of its data. Until
     * then, a refused token starts no erasure.
     */
    private boolean hasEnded(ConnectionProblemChangedEvent change, Tool tool) {
        return !tool.ended().isEmpty()
                && change.problem() == ConnectionProblemType.CREDENTIAL_REFUSED
                && connections.findByWorkspaceId(change.workspaceId()).stream()
                        .anyMatch(connection -> connection.id() == change.connectionId()
                                && connection.state() == ConnectionState.DISCONNECTED);
    }

    /** Asked at the moment of sending: an admin can erase the data before its date, and then nothing brings it back. */
    private boolean keepsData(ConnectionProblemChangedEvent change) {
        return removed.findErasureDate(change.workspaceId(), change.connectionId())
                .filter(date -> date.isAfter(clock.instant()))
                .isPresent();
    }

    private static String problem(ConnectionProblemType problem, Tool tool) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING -> "Hephaestus has no new " + tool.credential() + " for %1$s.";
            case CREDENTIAL_SHARED ->
                "Another workspace uses the same %1$s " + tool.credential()
                        + ", so Hephaestus does not renew it. Create a separate one for this workspace in %1$s.";
            case CREDENTIAL_REFUSED -> tool.refused();
            case PROVIDER_SUSPENDED -> "The workspace is suspended too, so nothing syncs and members cannot open it.";
            case PROVIDER_REFUSED ->
                "%1$s refuses the Hephaestus app, so nothing new syncs. In %1$s, check that the organization or account allows the app and the IP address of the Hephaestus server. If it allows both, the server log helps to find the reason.";
            case WEBHOOK_UNAVAILABLE ->
                "Hephaestus could not confirm a webhook in %1$s, so some changes may show only after a sync.";
            case CREDENTIAL_UNREADABLE, WEBHOOK_AT_OTHER_ADDRESS, WEBHOOK_CONNECTION_ERROR, WEBHOOK_HTTP_ERROR ->
                throw noEmail(problem);
        };
    }

    private static String repair(ConnectionProblemAction action, Tool tool) {
        return switch (action) {
            case REPLACE_TOKEN -> "Replace the " + tool.credential() + ".";
            case RECONNECT -> "To replace the " + tool.credential() + ", connect %1$s again.";
            case RESTORE_AT_PROVIDER ->
                "First unsuspend the app in %1$s. If an admin also suspended the workspace, select Resume workspace in its settings afterwards.";
            case GRANT_WEBHOOK_ACCESS -> tool.webhookAccess();
            case ASK_OPERATOR -> "Ask the operator of your Hephaestus instance to fix it.";
        };
    }

    // An alert can close without an answer of the provider, so no text claims that the provider confirmed the repair.
    // It can also be the first email that someone gets.
    private static String closed(ConnectionProblemType problem, Tool tool) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING, CREDENTIAL_SHARED ->
                "This alert about the %1$s " + tool.credential() + " is closed.";
            case CREDENTIAL_REFUSED -> "This alert about the connection to %1$s is closed." + tool.afterReconnect();
            case PROVIDER_SUSPENDED ->
                "If an admin also suspended the workspace, select Resume workspace in its settings.";
            case PROVIDER_REFUSED -> "This alert about the Hephaestus app in %1$s is closed.";
            case WEBHOOK_UNAVAILABLE -> "This alert about the webhooks in %1$s is closed.";
            case CREDENTIAL_UNREADABLE, WEBHOOK_AT_OTHER_ADDRESS, WEBHOOK_CONNECTION_ERROR, WEBHOOK_HTTP_ERROR ->
                throw noEmail(problem);
        };
    }

    /**
     * Whether an admin gets an email about the problem. An admin sees the others on the card and the page of the
     * connection.
     */
    static boolean announces(ConnectionProblemType problem) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING,
                    CREDENTIAL_SHARED,
                    CREDENTIAL_REFUSED,
                    PROVIDER_SUSPENDED,
                    PROVIDER_REFUSED,
                    WEBHOOK_UNAVAILABLE -> true;
            case CREDENTIAL_UNREADABLE, WEBHOOK_AT_OTHER_ADDRESS, WEBHOOK_CONNECTION_ERROR, WEBHOOK_HTTP_ERROR -> false;
        };
    }

    private static IllegalArgumentException noEmail(ConnectionProblemType problem) {
        return new IllegalArgumentException("No email announces " + problem);
    }

    /** The page with the control that fixes the problem, below the workspace address. */
    private static String path(ConnectionProblemChangedEvent change, ConnectionProblemAction action, Tool tool) {
        // A suspended app suspends the workspace, and a suspended workspace opens only its settings.
        return restoresAtProvider(change, action) ? "/admin/settings" : "/admin/integrations" + tool.page();
    }

    /** Where someone unsuspends the app. Until then, Hephaestus refuses to resume the workspace. */
    private static String providerUrl(ConnectionProblemChangedEvent change, ConnectionProblemAction action) {
        return restoresAtProvider(change, action) ? "https://github.com/settings/installations" : "";
    }

    private static boolean restoresAtProvider(ConnectionProblemChangedEvent change, ConnectionProblemAction action) {
        return !change.recovered() && action == ConnectionProblemAction.RESTORE_AT_PROVIDER;
    }

    /**
     * @param credential what an admin stores to connect the tool
     * @param webhookAccess what lets Hephaestus register webhooks, or empty if no webhook belongs to one connection
     * @param refused what a refused credential stops
     * @param ended what happened when the tool itself ended the connection, while its data waits for its date, or empty
     *     if it cannot
     * @param erased the same once that data no longer waits
     * @param afterReconnect what a new connection does not bring back after the old one ended, or empty
     */
    private record Tool(
            String name,
            String page,
            String credential,
            String webhookAccess,
            String refused,
            String ended,
            String erased,
            String afterReconnect) {
        static Tool of(IntegrationKind kind) {
            return switch (kind) {
                case GITHUB -> syncing(kind, "/scm", "token", "");
                case GITLAB ->
                    syncing(
                            kind,
                            "/scm",
                            "token",
                            "Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.");
                case SLACK ->
                    new Tool(
                            kind.displayName(),
                            "/slack",
                            "token",
                            "",
                            "Slack did not confirm the token that Hephaestus uses. Until Slack accepts a token again, Hephaestus does not use the Slack data of this workspace. This alone erases nothing. Messages are still deleted when their retention period ends. If someone removed the app in Slack, select Disconnect Slack, which erases the data now. If the app is still installed, allow the IP address of the Hephaestus server in the settings of the Slack app, or replace the token.",
                            "Slack ended the access of the Hephaestus app, for example because someone removed the app. Hephaestus no longer uses the messages, channels and conversations that it stored from Slack for this workspace. It deletes them, and the practice results and feedback that came from them, on the date that Administration → Integrations → Slack shows. To keep them, connect the same Slack workspace before that date. Hephaestus cannot use Slack until you connect it again.",
                            "Slack ended the access of the Hephaestus app, for example because someone removed the app. Hephaestus deletes the messages, channels and conversations that it stored from Slack for this workspace, and the practice results and feedback that came from them. To use Slack again, connect it, add each channel that you want, then select Activate monitoring in its menu.",
                            " If Hephaestus had already deleted the Slack data, add each channel that you want again, then select Activate monitoring in its menu.");
                case OUTLINE ->
                    new Tool(
                            kind.displayName(),
                            "/outline",
                            "API key",
                            "Check that the owner of the API key can manage webhooks in Outline. If they can, ask your instance operator to check the server log.",
                            "Outline refuses the API key that Hephaestus uses, for example because the key was deleted or has expired, or because Outline suspended its owner.",
                            "",
                            "",
                            "");
                case FIGMA -> syncing(kind, "", "token", "");
            };
        }

        private static Tool syncing(IntegrationKind kind, String page, String credential, String webhookAccess) {
            return new Tool(
                    kind.displayName(),
                    page,
                    credential,
                    webhookAccess,
                    "Nothing syncs from %1$s while it refuses the " + credential + ".",
                    "",
                    "",
                    "");
        }
    }
}
