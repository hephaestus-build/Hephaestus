package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the Reviews of a board say, for the text that Hephaestus writes on that board. Everybody who opens the board reads
 * it, so nothing here names a person. The caller has bound the workspace.
 */
public interface BoardFindings {
    /**
     * What this Review said about the board and nobody withdrew, in the words of a later correction. Nothing when the
     * version that it read has ended, or while a person whom the board names is removed.
     */
    List<Found> ofReview(long workspaceId, long itemId, UUID reviewId);

    /** The last Review of the board before this one that answered something. */
    Optional<UUID> previous(long workspaceId, long itemId, UUID reviewId);

    /**
     * Locks these versions of Findings and the versions of the board that they are about, until the transaction ends.
     *
     * @return false when one of them is gone, or a person corrected or withdrew it
     */
    boolean hold(long workspaceId, Collection<UUID> versionIds);

    /**
     * @param versionId the version of the Finding
     * @param boardVersion the version of the board that it is about
     * @param quotes what the board says at the places of the Finding, the place that it is about first
     */
    record Found(
            UUID versionId,
            UUID boardVersion,
            boolean positive,
            @Nullable String severity,
            String statement,
            @Nullable String explanation,
            List<String> quotes) {
        public Found {
            quotes = List.copyOf(quotes);
        }
    }
}
