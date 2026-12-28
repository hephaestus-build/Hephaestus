package de.tum.cit.aet.hephaestus.reviews.spi;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The feedback that the Mentor wrote from board reviews, for everybody who opens the board. The Mentor owns feedback, so
 * it implements this port. The caller checked the reader.
 */
public interface BoardFeedbackReads {
    /** What the Mentor has for each of the board's reviews. A review with nothing written or due is absent. */
    Map<UUID, OfReview> ofReviews(long workspaceId, long boardId, Collection<UUID> reviewIds);

    /**
     * @param due whether the Mentor still writes
     * @param written null while it writes, and where it wrote nothing
     */
    record OfReview(boolean due, @Nullable Written written) {}

    /**
     * @param cited the results that the feedback cites, in its order
     * @param restsOn every result that it rests on, cited or not: a reader who may not see one of them sees no feedback
     */
    record Written(UUID id, String body, Instant writtenAt, List<UUID> cited, List<UUID> restsOn) {
        public Written {
            cited = List.copyOf(cited);
            restsOn = List.copyOf(restsOn);
        }
    }
}
