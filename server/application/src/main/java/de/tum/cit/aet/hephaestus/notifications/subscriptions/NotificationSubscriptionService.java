package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredNotificationPreferences;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@WorkspaceAgnostic("Subscriptions belong to native accounts, not workspaces")
@Transactional(readOnly = true)
public class NotificationSubscriptionService implements RestoredNotificationPreferences {
    private final PrivacyJournal journal;
    private final NotificationSubscriptionRepository subscriptions;
    private final OwnerScope owners;
    private final AccountContactQuery contacts;
    private final EmailAvailability emailAvailability;
    private final Clock clock;
    private final UnaryOperator<String> sign;

    NotificationSubscriptionService(
            PrivacyJournal journal,
            NotificationSubscriptionRepository subscriptions,
            OwnerScope owners,
            AccountContactQuery contacts,
            EmailAvailability emailAvailability,
            Clock clock,
            StoredSystemSecrets secrets) {
        this.journal = journal;
        this.subscriptions = subscriptions;
        this.owners = owners;
        this.contacts = contacts;
        this.emailAvailability = emailAvailability;
        this.clock = clock;
        // A server that cannot open the key must fail at startup, before it accepts a notice for delivery.
        String key = "notification-unsubscribe";
        secrets.ensure(key, 32);
        sign = KeyedHash.function(secrets, key).orElseThrow();
    }

    /**
     * Stores the default of an account that made no choice, because the unsubscribe link needs a row. A stored choice
     * stays. The lock on the account keeps a concurrent erasure from leaving a row behind.
     */
    @Transactional
    public boolean prepareWorkspaceAlerts(long accountId) {
        owners.ofJob(accountId);
        if (!contacts.lockForNotification(accountId, true)) return false;
        var kind = NotificationSubscriptionKind.WORKSPACE_ALERTS;
        var existing = subscriptions.findByAccountIdAndKind(accountId, kind);
        if (existing.isPresent()) return existing.get().isEnabled();
        UUID id = UUID.randomUUID();
        subscriptions.insertEnabled(id, accountId, kind.name(), CanonicalDigest.sha256Hex(token(id, Instant.EPOCH)));
        return subscriptions
                .findByAccountIdAndKind(accountId, kind)
                .map(NotificationSubscription::isEnabled)
                .orElse(false);
    }

    /** A later opt-in must not revive an older optional request. */
    public Optional<String> unsubscribeToken(long accountId, NotificationSubscriptionKind kind, Instant requestedAt) {
        owners.ofJob(accountId);
        return subscriptions
                .findByAccountIdAndKind(accountId, kind)
                .filter(NotificationSubscription::isEnabled)
                .filter(row -> !row.getDecidedAt().isAfter(requestedAt))
                .map(row -> token(row.getId(), row.getDecidedAt()));
    }

    @Transactional
    public boolean unsubscribe(String token) {
        var account = subscriptions.unsubscribe(token);
        account.ifPresent(id -> {
            owners.ofJob(id);
            var row = subscriptions
                    .findByAccountIdAndKind(id, NotificationSubscriptionKind.WORKSPACE_ALERTS)
                    .orElseThrow();
            recordChoice(row);
        });
        return account.isPresent();
    }

    private void recordChoice(NotificationSubscription row) {
        journal.record(
                PrivacyJournalKind.CONNECTION_ALERTS_CHANGED,
                Map.of("accountId", row.getAccountId(), "enabled", row.isEnabled(), "decidedAt", row.getDecidedAt()));
    }

    @Override
    @Transactional
    public void restoreConnectionAlerts(long accountId, boolean enabled, Instant decidedAt) {
        owners.ofJob(accountId);
        if (!contacts.lockForNotification(accountId, false)) return;
        var kind = NotificationSubscriptionKind.WORKSPACE_ALERTS;
        var row = subscriptions.findByAccountIdAndKind(accountId, kind).orElseGet(() -> initialChoice(accountId, kind));
        if (!decidedAt.isAfter(row.getDecidedAt())) return;
        applyChoice(row, enabled, decidedAt);
        subscriptions.saveAndFlush(row);
    }

    private void applyChoice(NotificationSubscription row, boolean enabled, Instant decidedAt) {
        row.setEnabled(enabled, decidedAt);
        if (enabled) row.setUnsubscribeTokenHash(CanonicalDigest.sha256Hex(token(row.getId(), row.getDecidedAt())));
    }

    private NotificationSubscription initialChoice(long accountId, NotificationSubscriptionKind kind) {
        UUID id = UUID.randomUUID();
        return new NotificationSubscription(id, accountId, kind, CanonicalDigest.sha256Hex(token(id, Instant.EPOCH)));
    }

    private String token(UUID id, Instant since) {
        return sign.apply(id + "/" + since);
    }

    public NotificationPreferencesDTO get(long accountId) {
        owners.ofJob(accountId);
        return view(accountId, subscriptions.findAllByAccountIdOrderByKind(accountId));
    }

    @Transactional
    public NotificationPreferencesDTO update(
            long accountId, UpdateNotificationPreferencesDTO update, EntityTagPrecondition precondition) {
        owners.ofJob(accountId);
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
            row = initialChoice(accountId, kind);
            rows.add(row);
        }
        if (row.isEnabled() != update.workspaceAlerts()) {
            applyChoice(row, update.workspaceAlerts(), clock.instant());
            recordChoice(row);
        }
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
