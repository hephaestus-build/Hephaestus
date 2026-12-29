package de.tum.cit.aet.hephaestus.delivery.contract;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What a module wants to say outside Hephaestus. Delivery sends it later, and only if {@link MessageOwner} agrees. */
public interface Messages {
    /**
     * Keeps the message in the caller's transaction, and calls no tool. If a message with this key exists, the first one
     * stays as it is.
     */
    void want(Message message);

    /** One key for the life of a thread. The caller holds its decision until commit. */
    interface Threads {
        enum Change {
            NEW,
            WAITING,
            UNCHANGED,
            WITHDRAWN
        }

        void holdAll(long workspaceId, List<UUID> ids);

        /** The owner holds its rows of these threads and deletes them in the same transaction. */
        void erase(long workspaceId, List<UUID> ids);

        Change want(long workspaceId, UUID id, long accountId, boolean resolve, boolean stopped);

        boolean withdrawUnstarted(long workspaceId, UUID id);

        boolean current(long workspaceId, UUID id, int generation);

        record Attribution(
                boolean ours, boolean resolved, @Nullable String mismatchProvider) {}

        Attribution attribute(long workspaceId, UUID id, boolean resolved, @Nullable String actor);
    }
}
