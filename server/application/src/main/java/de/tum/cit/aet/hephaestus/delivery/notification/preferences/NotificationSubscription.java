package de.tum.cit.aet.hephaestus.delivery.notification.preferences;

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
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "notification_subscription",
        indexes = @Index(name = "idx_notification_subscription_delivery", columnList = "kind,enabled,account_id"),
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_notification_subscription_account_kind",
                    columnNames = {"account_id", "kind"}),
            @UniqueConstraint(name = "uk_notification_subscription_token", columnNames = "unsubscribe_token")
        })
@Getter
@NoArgsConstructor
class NotificationSubscription {
    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private NotificationSubscriptionKind kind;

    @Column(name = "unsubscribe_token", nullable = false, updatable = false)
    private UUID unsubscribeToken = UUID.randomUUID();

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "enabled_since")
    private @Nullable Instant enabledSince;

    @Version
    private long version;

    NotificationSubscription(long accountId, NotificationSubscriptionKind kind) {
        this.accountId = accountId;
        this.kind = kind;
        if (kind.enabledByDefault()) {
            setEnabled(true, Instant.EPOCH);
        }
    }

    void setEnabled(boolean enabled, Instant now) {
        if (enabled && !this.enabled) this.enabledSince = now;
        this.enabled = enabled;
    }
}
