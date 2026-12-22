package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailKind;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailMessage;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailNotice;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.delivery.notification.email.Emails;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaces.Undecided;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tells every owner that their workspace closed, and tells them again while no owner decides on its data. Each pass asks
 * for the email of every owner. The outbox drops it while it still has the last one, so an owner hears again once that
 * is deleted: {@code ActionExecutor.RETENTION} after it ended. Thus an owner who verifies an address later is told too,
 * and nobody hears twice within that time.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@RequiredArgsConstructor
@WorkspaceAgnostic("Finds the closed workspaces of the instance; each email names one of them to its own owner")
class ClosedWorkspaceEmails implements EmailNotice<ClosedWorkspaceEmails.Requested> {
    static final Duration EXPIRES_AFTER = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(ClosedWorkspaceEmails.class);
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm z", EmailRenderer.LOCALE);

    /** The region id, not {@code ZoneOffset.UTC}, so the email reads “UTC” and not “Z”. */
    private static final ZoneId UTC = ZoneId.of("UTC");

    private final ClosedWorkspaces closed;
    private final AccountContactQuery contacts;
    private final AccountDirectory accounts;
    private final AccountMembershipQuery memberships;
    private final EmailRenderer renderer;
    private final Emails emails;
    private final OutboundEgressGuard egress;
    private final TransactionTemplate transactions;
    private final Clock clock;

    record Requested(long workspaceId, Instant closedAt, Instant requestedAt, long accountId) {}

    @Scheduled(cron = "0 25 * * * *")
    @SchedulerLock(name = "closed-workspace-emails", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void requestDue() {
        // An email that this instance cannot send ends at once and keeps its key, so nobody would hear for 30 days.
        if (!emails.configured() || !egress.deliveryAllowed("closed-workspace-emails")) return;
        for (Undecided workspace : closed.undecided()) {
            for (long accountId : memberships.ownerAccountIds(workspace.workspaceId())) {
                if (contacts.activeVerifiedPrimaryEmail(accountId).isEmpty()) continue;
                try {
                    request(new Requested(workspace.workspaceId(), workspace.closedAt(), clock.instant(), accountId));
                } catch (RuntimeException e) {
                    log.warn(
                            "Could not queue closed workspace email, the next pass tries again: workspaceId={}, errorType={}",
                            workspace.workspaceId(),
                            e.getClass().getName());
                }
            }
        }
    }

    // Keep the account lock until the outbox write commits, so an erasure waits for the row and removes it.
    private void request(Requested due) {
        transactions.executeWithoutResult(status -> {
            if (contacts.lockForNotification(due.accountId(), true)) emails.enqueue(this, due);
        });
    }

    @Override
    public EmailKind kind() {
        return EmailKind.WORKSPACE_CLOSED;
    }

    @Override
    public Class<Requested> eventType() {
        return Requested.class;
    }

    @Override
    public Address address(Requested due) {
        return new Address(
                due.workspaceId() + ":" + due.closedAt() + ":" + due.accountId(),
                due.accountId(),
                due.workspaceId(),
                due.requestedAt().plus(EXPIRES_AFTER));
    }

    @Override
    public Prepared prepare(Requested due) {
        var current = closed.undecided().stream()
                .filter(workspace -> workspace.workspaceId() == due.workspaceId()
                        && workspace.closedAt().equals(due.closedAt()))
                .findFirst();
        var workspace = memberships.workspace(due.workspaceId());
        if (current.isEmpty() || workspace.isEmpty()) {
            return Prepared.withhold(Outcome.EXPIRED);
        }
        var recipient = contacts.activeVerifiedPrimaryEmail(due.accountId());
        if (recipient.isEmpty()
                || !memberships.ownerAccountIds(due.workspaceId()).contains(due.accountId())) {
            return Prepared.withhold(Outcome.NO_RECIPIENT);
        }
        var closedAt =
                WHEN.withZone(accounts.timeZone(due.accountId()).orElse(UTC)).format(due.closedAt());
        var rendered = renderer.render(
                EmailKind.WORKSPACE_CLOSED,
                Map.of(
                        "summary",
                        "The workspace “" + workspace.get().workspaceName() + "” closed on " + closedAt
                                + ", because the Hephaestus app was uninstalled in GitHub.",
                        "reopen",
                        current.get().reopens()
                                ? "To reopen the workspace, install the app again on the same GitHub organization. If an admin also suspended it, resume it afterwards."
                                : "This workspace cannot reopen: a new installation on a personal GitHub account makes a new workspace.",
                        "workspaceSlug",
                        workspace.get().workspaceSlug()));
        return Prepared.send(EmailMessage.of(EmailKind.WORKSPACE_CLOSED, recipient.get(), rendered));
    }
}
