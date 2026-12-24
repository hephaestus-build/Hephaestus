package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** The Disagree and Not applicable answers of a developer that stand now: a conversation does not raise their problems. */
public interface ProblemAnswers {
    /** Each of the problems whose feedback the developer has answered by now, on any review, with the answer. */
    Map<UUID, FeedbackResolution> answeredNow(long workspaceId, long developerId, Collection<UUID> problemIds);
}
