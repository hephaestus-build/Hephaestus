package de.tum.cit.aet.hephaestus.delivery.contract;

import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The module that wants a message decides whether it may still go. */
public interface MessageOwner {
    /**
     * May a message start to go to this place now? Delivery asks in the transaction that records the start, before it
     * locks anything of its own. False ends the message. Delivery asks again before each further write.
     */
    boolean mayGo(long workspaceId, Message.Place place);

    /** A thread address includes the first comment so a writer can check who owns the thread. */
    record Address(UUID copyId, String threadRef, @Nullable String externalRef) {}

    sealed interface Destination permits ThreadPlace, Missing {}

    enum Missing implements Destination {
        OBSOLETE,
        GONE,
        UNAVAILABLE
    }

    record ThreadPlace(
            long workspaceId,
            long itemId,
            long accountId,
            String tool,
            long connectionId,
            @Nullable String providerAccountId,
            String serverUrl,
            String subject,
            Address address,
            String version,
            @Nullable String baseVersion)
            implements Destination {}

    enum End {
        DONE,
        GONE,
        UNAVAILABLE,
        UNSUPPORTED,
        WITHDRAWN,
        WRITTEN_BY_ANOTHER_ACCOUNT,
        REPLIED,
        FAILED
    }

    enum Permission {
        GO,
        REPLAN,
        STOP
    }

    interface Threads {
        Optional<Long> connectionId(long workspaceId, UUID id);

        Destination place(long workspaceId, UUID id, int generation, boolean check);

        /** Refreshes the server URL and subject from stored work after the write fence, without contacting the tool. */
        Destination current(ThreadPlace pinned);

        /** Locks the person and the work before the owner row. REPLAN keeps the request open for a new address. */
        Permission mayGo(long workspaceId, UUID id, ThreadPlace place, int generation);

        boolean hold(long workspaceId, UUID id);

        void ended(long workspaceId, UUID id, End end);

        void taken(long workspaceId, UUID id);
    }
}
