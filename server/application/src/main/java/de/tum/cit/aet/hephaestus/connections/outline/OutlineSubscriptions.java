package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.connections.outline.OutlineAccess.Grant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The change-notification subscription that an Outline connection stores. Each registration is recorded first. */
@NamedInterface(name = "api", propagate = false)
public interface OutlineSubscriptions {
    /** What the connection stores, or empty when it is gone. */
    Optional<Stored> find(Grant grant);

    /**
     * Records a registration before Outline is asked for it, so that a subscription whose answer is lost is found and
     * removed. The caller must have no transaction that spans the request.
     *
     * @param marker the part of the subscription name that only this registration uses
     */
    UUID begin(Grant grant, String marker, String deliveryUrl);

    /**
     * Stores the new subscription and closes the record.
     *
     * @return {@code false} when the connection or its key changed since {@link #begin}. The subscription is then removed.
     */
    boolean complete(Grant grant, UUID registration, String subscriptionId, String route);

    /** Closes the record of a registration that was never sent. */
    void abandon(Grant grant, UUID registration);

    /** Requests the removal of the stored subscription at Outline. */
    void retire(Grant grant);

    @NamedInterface(name = "api", propagate = false)
    record Stored(@Nullable String subscriptionId, @Nullable String route) {}
}
