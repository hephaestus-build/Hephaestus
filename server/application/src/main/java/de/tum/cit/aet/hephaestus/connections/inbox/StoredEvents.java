package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import java.util.List;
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
     * Erases one provider's events that wait for a handler, and one producer's terminal copies. In a suspended workspace
     * the first ones would wait until its resume.
     */
    int deleteQueuedAndHandledByHeader(long workspaceId, IntegrationKind provider, String key, String value);

    /**
     * Ends one provider's events that have this value in the header and are not handled yet, failed events included, and
     * empties their payload. A header can hold several values, with commas between them. This waits for an open step of a
     * handler that holds such an event, and the handler commits no step after it. So a later read sees all that the event
     * stored. The event that this thread handles stays as it is. Share the workspace before the step of that event is
     * claimed. A purge then waits there, and not for one of these events.
     */
    int endByHeader(long workspaceId, IntegrationKind provider, String key, String value);

    /**
     * Whether an earlier event with the same value of this header as the one that this thread handles is not handled
     * yet. An event that waits for a credential does not hold the later ones, so a change can arrive before what it
     * changes.
     */
    boolean followsOpenEvent(String header);

    /**
     * The payloads of the later events that are not handled yet and have the same value of this header as the one that
     * this thread handles, oldest first.
     */
    List<byte[]> laterOpenPayloads(String header);

    /**
     * {@link EventAttempt#isTooLateToRespond} of the event that this thread handles, and false on every other thread. A
     * handler asks its attempt. This is for a service that a sync calls too: a sync on the thread of the handler reads
     * the item of the late event, while one that the handler starts on another thread is a sync like any other.
     */
    boolean isTooLateToRespond();

    /**
     * {@link #isTooLateToRespond()} for work that a sync found: also true when the provider dates it longer ago than the
     * limit of a late event, or gives no date.
     *
     * @param actedAt when the work happened at the provider, not when the sync read it
     */
    boolean isTooLateToRespond(@Nullable Instant actedAt);
}
