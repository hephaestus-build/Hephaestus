package de.tum.cit.aet.hephaestus.context.integrations.figma.connections;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** A sync can report only changes to an active subscription of this selection. */
public interface FigmaRecovery {
    interface Subscription {
        void version(String revision, Instant at);

        void comment(String id, Instant at);
    }

    Optional<Subscription> subscription(Receiver receiver, UUID selection, String scope, String file);
}
