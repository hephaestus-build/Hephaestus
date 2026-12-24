package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess.Grant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The connection that a verified webhook delivery of Outline belongs to. */
public interface OutlineDeliveries {
    /**
     * The usable connection that registered {@code subscriptionId} and receives its deliveries on {@code route}. Empty
     * if the subscription is not known, the delivery came in on another route, or the connection may no longer be used.
     * The delivery then has no effect.
     */
    Optional<Grant> forDelivery(String subscriptionId, @Nullable String route);

    /**
     * The active connection that registered {@code subscriptionId} and receives its deliveries on {@code route}, for a
     * deletion. A deletion only removes stored data and asks Outline nothing. So the workspace can be suspended, Outline
     * can refuse the key, and the operator can have removed the server from the allowed ones.
     */
    Optional<WorkspaceConnectionRef> forDeletion(String subscriptionId, @Nullable String route);
}
