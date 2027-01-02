package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@PersonOwned
@Entity
@Table(
        name = "notification_subscription",
        indexes = @Index(name = "idx_notification_subscription_delivery", columnList = "kind,enabled,account_id"),
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_notification_subscription_account_kind",
                    columnNames = {"account_id", "kind"}),
            @UniqueConstraint(name = "uk_notification_subscription_token", columnNames = "unsubscribe_token_hash")
        })
@Getter
@NoArgsConstructor
class NotificationSubscription {
    @Id
    private UUID id;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private NotificationSubscriptionKind kind;

    @Column(name = "unsubscribe_token_hash", nullable = false, length = 64)
    private String unsubscribeTokenHash;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "enabled_since")
    private @Nullable Instant enabledSince;

    @Version
    private long version;

    NotificationSubscription(UUID id, long accountId, NotificationSubscriptionKind kind, String tokenHash) {
        this.id = id;
        this.unsubscribeTokenHash = tokenHash;
        this.accountId = accountId;
        this.kind = kind;
        setEnabled(true, Instant.EPOCH);
    }

    void setUnsubscribeTokenHash(String hash) {
        this.unsubscribeTokenHash = hash;
    }

    void setEnabled(boolean enabled, Instant now) {
        if (enabled && !this.enabled) {
            // PostgreSQL persists microseconds. A later opt-in must have its own link, even on a fixed clock.
            Instant start = now.truncatedTo(ChronoUnit.MICROS);
            this.enabledSince = enabledSince != null && !start.isAfter(enabledSince)
                    ? enabledSince.plus(1, ChronoUnit.MICROS)
                    : start;
        }
        this.enabled = enabled;
    }
}
