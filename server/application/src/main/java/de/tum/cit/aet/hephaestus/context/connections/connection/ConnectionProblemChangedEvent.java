package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/**
 * A connection problem that an admin should hear about, or the end of one that was published. It is never a generic
 * connect or disconnect notification. A problem that can still end by itself is stored without this event.
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionProblemChangedEvent(
        long connectionId,
        long workspaceId,
        @ContentFree IntegrationKind kind,
        ConnectionProblemType problem,
        boolean recovered,
        long revision,
        Instant occurredAt) {}
