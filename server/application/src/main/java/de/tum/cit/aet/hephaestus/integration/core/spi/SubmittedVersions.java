package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Whether the submitted versions that reviews of team work read still exist (ADR 0165). The module that stores
 * submitted work implements it. An end is permanent: a version that has ended never becomes available again.
 */
public interface SubmittedVersions {

    /** The state of each of {@code versions}, all of one workspace. */
    Map<Ref, State> states(long workspaceId, Collection<Ref> versions);

    /**
     * The title of each of {@code versions} that is {@link State#AVAILABLE} at this read, by the same rule as
     * {@link #states}, and that has one. Any other version is absent, never an empty title. The title is team content:
     * this port checks no membership, so the caller applies the audience rule of the review that names the version
     * first (ADR 0167 decision 3).
     */
    Map<Ref, String> titles(long workspaceId, Collection<Ref> versions);

    /**
     * The elements of {@code version}'s main snapshot that have one of {@code elementIds}, by id, while the version is
     * {@link State#AVAILABLE} by the rule of {@link #states}. An id that the snapshot does not hold is absent, and so is
     * every id of a version that is not available. Each element is read from what the indexer stored, never from text
     * that a caller sends. It is team content: this port checks no membership, as for {@link #titles}.
     */
    Map<String, Element> elements(long workspaceId, Ref version, Collection<String> elementIds);

    /**
     * The number of each of {@code versions} in its item, in any state: a review keeps naming the version it read after
     * the version ends. An unknown version is absent.
     */
    Map<Ref, Integer> numbers(long workspaceId, Collection<Ref> versions);

    /**
     * The state of {@code version}, with its row share-locked until the caller's transaction ends. A withdrawal, an
     * erasure or a removal beside it waits for that end, or committed before and is read here. Only an expiry date
     * passes without a write. Requires a transaction.
     */
    State hold(long workspaceId, Ref version);

    /** The id of every version that {@code accountId} submitted, in any state and any workspace. */
    List<UUID> submittedBy(long accountId);

    /**
     * Share-locks the versions of the team's items among {@code versionIds}, in id order, until the caller's transaction
     * ends. Another team's version stays unlocked. It says nothing about their state. Requires a transaction.
     */
    void holdAll(long workspaceId, UUID teamId, Collection<UUID> versionIds);

    /** The team item of each of {@code versionIds} that the workspace stores, in any state. */
    Map<UUID, Long> itemsOf(long workspaceId, Collection<UUID> versionIds);

    /**
     * Locks every version of the workspace for update, in id order, until the caller's transaction ends. A workspace
     * purge calls it before it locks results or redacts, so a job that ends a version of the workspace waits for the
     * purge. Requires a transaction.
     */
    void lockWorkspace(long workspaceId);

    /** A version of one team item. */
    record Ref(long teamItemId, UUID versionId) {
        /** The version that a review's rows name, or null where they name none that a writer may record. */
        public static @Nullable Ref of(@Nullable Long teamItemId, @Nullable String versionId) {
            if (teamItemId == null || versionId == null) return null;
            try {
                var id = UUID.fromString(versionId);
                // fromString also reads shortened groups, which would then name another version than the row does.
                return id.toString().equals(versionId) ? new Ref(teamItemId, id) : null;
            } catch (IllegalArgumentException notAVersionId) {
                return null;
            }
        }
    }

    /** One element of a snapshot, as the indexer stored it: its kind, its label and its text lines. */
    record Element(String id, String kind, String label, List<String> text) {}

    enum State {
        AVAILABLE,
        /** Withdrawn, erased, expired or past its expiry date, or its team item is removed or gone. */
        ENDED,
        /** The team item stands and holds no such version, which no writer should record. */
        UNKNOWN
    }
}
