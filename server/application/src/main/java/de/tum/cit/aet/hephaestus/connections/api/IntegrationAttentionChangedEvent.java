package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;

/** An observed connection problem or its recovery, never a generic connect/disconnect notification. */
public record IntegrationAttentionChangedEvent(
        long connectionId,
        long workspaceId,
        IntegrationKind kind,
        Problem problem,
        boolean recovered,
        long revision,
        Instant occurredAt) {
    public enum Problem {
        CREDENTIAL_EXPIRING,
        CREDENTIAL_REVOKED,
        PROVIDER_SUSPENDED,
        /** The provider refused every webhook Hephaestus can register, so changes arrive only with a sync. */
        WEBHOOK_UNAVAILABLE,
        /** A stored webhook posts to another public address and no move was confirmed, so Hephaestus leaves it alone. */
        WEBHOOK_AT_OTHER_ADDRESS
    }
}
