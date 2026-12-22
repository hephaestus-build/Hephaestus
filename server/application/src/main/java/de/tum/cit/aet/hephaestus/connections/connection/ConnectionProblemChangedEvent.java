package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/** An observed connection problem or its recovery, never a generic connect/disconnect notification. */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionProblemChangedEvent(
        long connectionId,
        long workspaceId,
        IntegrationKind kind,
        ConnectionProblemType problem,
        boolean recovered,
        long revision,
        Instant occurredAt) {}
