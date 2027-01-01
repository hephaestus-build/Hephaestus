package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Access began or works again. A first read also follows the end of a provider pause.
 * A new grant without a gap changes what a page can show but calls for no read.
 *
 * @param readAfter a read that began before this time can have missed work, or null if access continued
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionAccessRestoredEvent(
        long connectionId,
        long workspaceId,
        @ContentFree IntegrationKind kind,
        long generation,
        boolean initial,
        @Nullable Instant readAfter) {}
