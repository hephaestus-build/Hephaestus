package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;

/** An observed connection problem or its recovery, never a generic connect/disconnect notification. */
public record IntegrationAttentionChangedEvent(
        long connectionId,
        long workspaceId,
        IntegrationKind kind,
        ConnectionProblemType problem,
        boolean recovered,
        long revision,
        Instant occurredAt) {}
