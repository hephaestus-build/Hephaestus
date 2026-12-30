package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a module can ask of the stored deliveries: to erase its content, and how the delivery that this thread handles
 * stands to the others.
 */
@NamedInterface(name = "inbox", propagate = false)
public interface StoredEvents {
    /**
     * Deletes every event of one provider resource, including leased events, in the caller's transaction.
     * Later write steps and completion are fenced by the event row and its lease epoch.
     */
    int deleteResource(long workspaceId, IntegrationKind provider, String resource);

    /**
     * Deletes the provider's queued, leased and failed events.
     * A handler that loses its event cannot commit a later write or settle the lease.
     */
    int deleteForDisconnect(long workspaceId, IntegrationKind provider);

    /**
     * Ends one provider's unhandled and failed events about this resource and empties their payloads. This waits for
     * an open step of a handler that holds such an event. The handler commits no step after that. So a later read sees
     * all that the event stored. The event that this thread handles stays as it is. Share the workspace before the step
     * of that event is claimed. A purge then waits there, and not for one of these events.
     */
    int endAbout(long workspaceId, IntegrationKind provider, String resource);

    /** As {@link #endAbout(long, IntegrationKind, String)}, for a resource whose ID is known only to one connection. */
    int endAbout(long workspaceId, IntegrationKind provider, long connectionId, String resource);

    /**
     * Ends one provider's unhandled and failed events whose content has one of these names and matches, and empties their
     * payloads. As with {@link #endAbout}, this waits for an open step and the handler commits no step after it. An event
     * that arrives after the read stays, so the caller holds a lock that keeps such an event out. Pass all names of one
     * transaction at once, so that it locks the events in id order.
     */
    int endNaming(long workspaceId, IntegrationKind provider, Collection<String> names, Predicate<byte[]> matches);

    /**
     * Whether an earlier event that shares a resource with the one that this thread handles is not handled
     * yet. An event that waits for a credential does not hold the later ones, so a change can arrive before what it
     * changes.
     */
    boolean followsOpenEvent();

    /**
     * The payloads of the later events that are not handled yet and share a resource with the one that
     * this thread handles, oldest first.
     */
    List<byte[]> laterOpenPayloads();

    /**
     * {@link EventSteps#isTooLateToRespond} of the event that this thread handles, and false on every other thread. A
     * handler asks its attempt. This is for a service that a sync calls too: a sync on the thread of the handler reads
     * the item of the late event, while one that the handler starts on another thread is a sync like any other.
     */
    boolean isTooLateToRespond();

    /**
     * {@link #isTooLateToRespond()} for work that a sync found, or that a webhook showed without naming it: also true when the provider dates it longer ago than the
     * limit of a late event, or gives no date.
     *
     * @param actedAt when the work happened at the provider, not when Hephaestus read it
     */
    boolean isTooLateToRespond(@Nullable Instant actedAt);
}
