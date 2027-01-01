package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.reviews.feedback.dto.OwnFeedbackRefDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The feedback that rests on a check, as its developer may see it. The personal holds the feedback and answers. */
@NamedInterface(name = "check", propagate = false)
public interface CheckFeedback {

    /**
     * The developer's own feedback on each of {@code checkIds}, keyed by check id. Only the {@linkplain
     * FeedbackState#VISIBLE_TO_DEVELOPER states the developer may learn of} are read. A withdrawn piece is left out, as
     * the profile overview and the response guard read it: it accepts no response. A restore returns it with its earlier
     * response.
     */
    Map<UUID, List<OwnFeedbackRefDTO>> own(long workspaceId, long developerId, Collection<UUID> checkIds);
}
