package de.tum.cit.aet.hephaestus.notifications;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery.Role;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemChangedEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailKind;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailMessage;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailNotice;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailUnsubscribeLinks;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.Emails;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionKind;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkspaceAlertEmailListener implements EmailNotice<WorkspaceAlertEmailRequested> {
    static final Duration EXPIRES_AFTER = Duration.ofHours(24);

    private final ConnectionProblemQuery problems;
    private final EndedConnections endedConnections;
    private final AccountMembershipQuery memberships;
    private final AccountContactQuery contacts;
    private final NotificationSubscriptionService subscriptions;
    private final EmailRenderer renderer;
    private final Emails emails;
    private final EmailUnsubscribeLinks unsubscribeLinks;
    private final Clock clock;
    private final List<Tool> tools;
    private final Connections connections;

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
        var tool = tools.stream()
                .filter(candidate -> candidate.kind().equals(change.kind()))
                .findFirst()
                .orElseGet(() -> Tool.syncing(change.kind(), "token", "", ""));
        // The outbox retains the key. Resolve the name against the installed catalog when sending.
        var declared = connections.tools().get(change.kind().path());
        String displayName = declared == null ? tool.kind().displayName() : declared.displayName();
        var ended = findEnd(change, tool);
        var rendered = renderer.render(
                EmailKind.WORKSPACE_ALERT,
                Map.of(
                        "alert",
                        subject(change, tool, ended.isPresent()) + (change.recovered() ? ".RECOVERED" : ""),
                        "integration",
                        displayName,
                        "description",
                        description(change, action, tool, ended, displayName),
                        "path",
                        path(change),
                        "providerUrl",
                        restoresAtProvider(change, action) ? tool.providerUrl() : "",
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
            ConnectionProblemChangedEvent change,
            ConnectionProblemAction action,
            Tool tool,
            Optional<EndedConnection> ended,
            String displayName) {
        String text;
        if (change.recovered()) text = closed(change.problem(), tool);
        else if (ended.isEmpty()) text = problem(change.problem(), tool) + " " + repair(action, tool);
        else text = keepsData(ended.get()) ? tool.ended() + tool.afterReconnect() : tool.erased();
        return text.formatted(displayName);
    }

    /**
     * A tool that can end the connection itself has words for it. That end also starts the erasure of its data. Until
     * then, a refused token starts no erasure.
     */
    private Optional<EndedConnection> findEnd(ConnectionProblemChangedEvent change, Tool tool) {
        return tool.ended().isEmpty() || change.problem() != ConnectionProblemType.CREDENTIAL_REFUSED
                ? Optional.empty()
                : endedConnections.find(change.workspaceId(), change.connectionId());
    }

    /** Asked at the moment of sending: an admin can erase the data before its date, and then nothing brings it back. */
    private boolean keepsData(EndedConnection ended) {
        return ended.eraseAfter() != null && ended.eraseAfter().isAfter(clock.instant());
    }

    private static String problem(ConnectionProblemType problem, Tool tool) {
        return switch (problem) {
            case CREDENTIAL_EXPIRING -> "Hephaestus has no new " + tool.credential() + " for %1$s.";
            case CREDENTIAL_SHARED ->
                "Another workspace uses the same %1$s " + tool.credential()
                        + ", so Hephaestus does not renew it. Create a separate one for this workspace in %1$s.";
            case CREDENTIAL_REFUSED -> tool.refused();
            case PROVIDER_SUSPENDED ->
                "Until the suspension ends, Hephaestus syncs nothing from %1$s and posts no feedback there. The rest of the workspace keeps working.";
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
                "Unsuspend the app in %1$s. A sync then starts by itself. If an admin also suspended the workspace, select Resume workspace in its settings afterwards.";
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

    /**
     * The connection with the control that fixes the problem, below the workspace address. A workspace can have
     * several connections of one tool, so the address names the connection and not the tool.
     */
    private static String path(ConnectionProblemChangedEvent change) {
        return "/admin/integrations?detail=connection:" + change.connectionId();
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
    public record Tool(
            IntegrationKind kind,
            String providerUrl,
            String credential,
            String webhookAccess,
            String refused,
            String ended,
            String erased,
            String afterReconnect) {
        public static Tool syncing(IntegrationKind kind, String credential, String webhookAccess, String providerUrl) {
            return new Tool(
                    kind,
                    providerUrl,
                    credential,
                    webhookAccess,
                    "Nothing syncs from %1$s while it refuses the " + credential + ".",
                    "",
                    "",
                    "");
        }
    }
}
