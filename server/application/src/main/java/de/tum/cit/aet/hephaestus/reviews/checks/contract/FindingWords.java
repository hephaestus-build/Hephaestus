package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The words and the places of Findings. */
public interface FindingWords {
    /**
     * These versions of Findings. A version is missing when it does not exist, or while the erasure of a person runs whom
     * it is about or whom it quotes. The caller has bound the workspace, and decides who may read the words.
     */
    Map<UUID, Words> of(long workspaceId, Collection<UUID> versionIds);

    /** @param places where it can be seen in the item itself: the place that it is about first, then the quoted ones */
    record Words(UUID findingId, String statement, @Nullable String explanation, List<Place> places) {
        public Words {
            places = List.copyOf(places);
        }
    }

    /**
     * @param partType the kind of the part, such as a file or a comment. Null for the item as a whole
     * @param from the first line, or null when the whole part is meant
     * @param removed whether the lines are only in the old version, so that no comment can stand there
     */
    record Place(
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable Integer from,
            @Nullable Integer to,
            boolean removed) {}
}
