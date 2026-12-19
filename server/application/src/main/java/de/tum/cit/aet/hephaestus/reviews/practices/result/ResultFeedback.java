package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The feedback that rests on a result, as its developer may see it. The mentor holds the feedback and answers. */
public interface ResultFeedback {

    /**
     * The developer's own feedback on each of {@code resultIds}, keyed by result id. Only the {@linkplain
     * FeedbackState#VISIBLE_TO_DEVELOPER states the developer may learn of} are read. A withdrawn piece is left out, as
     * the profile overview and the response guard read it: it accepts no response. A restore returns it with its earlier
     * response.
     */
    Map<UUID, List<OwnFeedbackRefDTO>> own(long workspaceId, long developerId, Collection<UUID> resultIds);
}
