package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.connections.provider.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;

/**
 * Something Hephaestus can do with a provider. An adapter declares each value as supported or missing in its
 * {@link Capabilities}, and a {@link CapabilityImplementation} carries each supported one out.
 */
public enum Capability {
    /** A workspace connects and disconnects it through its {@link ConnectionStrategy}. */
    CONNECT,
    /** It reports changes through authenticated deliveries. */
    WEBHOOK_INGEST,
    /** Hephaestus obtains or renews the workspace's token before it expires, with no action by an admin. */
    TOKEN_REFRESH,
    /** Hephaestus posts feedback on the reviewed work. */
    FEEDBACK_DELIVERY,
    /** Hephaestus anchors feedback to a line of the reviewed work. */
    INLINE_FEEDBACK,
    /** Hephaestus writes messages in its conversations. */
    MESSAGING,
}
