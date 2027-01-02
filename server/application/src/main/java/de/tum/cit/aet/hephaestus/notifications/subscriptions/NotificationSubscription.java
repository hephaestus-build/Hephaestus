package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

@PersonOwned
@Entity
@Table(
        name = "notification_subscription",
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

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt = Instant.EPOCH;

    @Version
    private long version;

    NotificationSubscription(UUID id, long accountId, NotificationSubscriptionKind kind, String tokenHash) {
        this.id = id;
        this.unsubscribeTokenHash = tokenHash;
        this.accountId = accountId;
        this.kind = kind;
        this.enabled = true;
    }

    void setUnsubscribeTokenHash(String hash) {
        this.unsubscribeTokenHash = hash;
    }

    void setEnabled(boolean enabled, Instant now) {
        // A later opt-in must have its own link, even when both choices fall in one PostgreSQL microsecond.
        Instant decision = now.truncatedTo(ChronoUnit.MICROS);
        this.decidedAt = decision.isAfter(decidedAt) ? decision : decidedAt.plus(1, ChronoUnit.MICROS);
        this.enabled = enabled;
    }
}
