package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Whether the submitted versions that reviews read still exist: the versions of a board that members sent (ADR 0165). The
 * module that stores submitted work implements it. An end is permanent: a version that has ended never becomes available
 * again.
 */
public interface SubmittedVersions {

    /** The state of each of {@code versions}, all of one workspace. */
    Map<Ref, State> states(long workspaceId, Collection<Ref> versions);

    /** The number of each of {@code versions} in its board. A version that no longer exists is absent. */
    Map<Ref, Integer> numbers(long workspaceId, Collection<Ref> versions);

    /**
     * The state of {@code version}, with its row share-locked until the caller's transaction ends. A deletion or an
     * erasure beside it waits for that end, or committed before and is read here. Only an expiry date passes without a
     * write. Requires a transaction.
     */
    State hold(long workspaceId, Ref version);

    /**
     * Share-locks {@code versionIds}, in id order, until the caller's transaction ends. It says nothing about their
     * state. Requires a transaction.
     */
    void holdAll(long workspaceId, Collection<UUID> versionIds);

    /**
     * Locks every version of the workspace for update, in id order, until the caller's transaction ends. A workspace
     * purge calls it before it locks results or redacts, so a job that ends a version of the workspace waits for the
     * purge. Requires a transaction.
     */
    void lockWorkspace(long workspaceId);

    /** A version of one board. */
    record Ref(long boardId, UUID versionId) {
        /** The version that a review's rows name, or null where they name none that a writer may record. */
        public static @Nullable Ref of(@Nullable Long boardId, @Nullable String versionId) {
            if (boardId == null || versionId == null) return null;
            try {
                var id = UUID.fromString(versionId);
                // fromString also reads shortened groups, which would then name another version than the row does.
                return id.toString().equals(versionId) ? new Ref(boardId, id) : null;
            } catch (IllegalArgumentException notAVersionId) {
                return null;
            }
        }
    }

    enum State {
        AVAILABLE,
        /** Deleted by its sender, erased or past its expiry date, or no version of this board. */
        ENDED
    }
}
