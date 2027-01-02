package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Subscriptions belong to native accounts, not workspaces")
@Transactional(readOnly = true)
public class NotificationSubscriptionService {
    private final NotificationSubscriptionRepository subscriptions;
    private final AccountContactQuery contacts;
    private final EmailAvailability emailAvailability;
    private final Clock clock;

    public boolean isEnabled(long accountId, NotificationSubscriptionKind kind) {
        return subscriptions
                .findByAccountIdAndKind(accountId, kind)
                .map(NotificationSubscription::isEnabled)
                .orElse(true);
    }

    /**
     * Stores the default of an account that made no choice, because the unsubscribe link needs a row. A stored choice
     * stays. The lock on the account keeps a concurrent erasure from leaving a row behind.
     */
    @Transactional
    public boolean prepareWorkspaceAlerts(long accountId) {
        if (!contacts.lockForNotification(accountId, true)) return false;
        subscriptions.insertEnabled(accountId, NotificationSubscriptionKind.WORKSPACE_ALERTS.name());
        return true;
    }

    /** A later opt-in must not revive an older optional request. */
    public Optional<String> unsubscribeToken(long accountId, NotificationSubscriptionKind kind, Instant requestedAt) {
        return subscriptions
                .findByAccountIdAndKind(accountId, kind)
                .filter(NotificationSubscription::isEnabled)
                .filter(row ->
                        row.getEnabledSince() != null && !row.getEnabledSince().isAfter(requestedAt))
                .map(row -> row.getUnsubscribeToken().toString());
    }

    @Transactional
    public void unsubscribe(String token) {
        UUID id;
        try {
            id = UUID.fromString(token);
        } catch (IllegalArgumentException invalid) {
            return;
        }
        subscriptions.findByUnsubscribeToken(id).ifPresent(s -> s.setEnabled(false, clock.instant()));
    }

    public NotificationPreferencesDTO get(long accountId) {
        return view(accountId, subscriptions.findAllByAccountIdOrderByKind(accountId));
    }

    @Transactional
    public NotificationPreferencesDTO update(
            long accountId, UpdateNotificationPreferencesDTO update, EntityTagPrecondition precondition) {
        List<NotificationSubscription> rows = new ArrayList<>(subscriptions.findForUpdate(accountId));
        var kind = NotificationSubscriptionKind.WORKSPACE_ALERTS;
        boolean enablingEmail = update.workspaceAlerts() && !enabled(rows, kind);
        if (enablingEmail && contacts.activeVerifiedPrimaryEmail(accountId).isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The account must be active and have a verified email address.");
        }
        if (!precondition.matches(version(rows))) {
            throw new ResponseStatusException(
                    HttpStatus.PRECONDITION_FAILED,
                    "The notification preferences changed. Reload them before you save.");
        }

        NotificationSubscription row =
                rows.stream().filter(s -> s.getKind() == kind).findFirst().orElse(null);
        if (row == null) {
            row = new NotificationSubscription(accountId, kind);
            rows.add(row);
        }
        row.setEnabled(update.workspaceAlerts(), clock.instant());
        subscriptions.saveAllAndFlush(rows);
        return view(accountId, rows);
    }

    private NotificationPreferencesDTO view(long accountId, List<NotificationSubscription> rows) {
        return new NotificationPreferencesDTO(
                contacts.activeVerifiedPrimaryEmail(accountId).isPresent(),
                emailAvailability.configured(),
                enabled(rows, NotificationSubscriptionKind.WORKSPACE_ALERTS),
                EntityTagPrecondition.format(version(rows)));
    }

    private static boolean enabled(List<NotificationSubscription> rows, NotificationSubscriptionKind kind) {
        return rows.stream()
                .filter(s -> s.getKind() == kind)
                .findFirst()
                .map(NotificationSubscription::isEnabled)
                .orElse(true);
    }

    private static String version(List<NotificationSubscription> rows) {
        return rows.stream().map(s -> Long.toString(s.getVersion())).findFirst().orElse("-1");
    }
}
