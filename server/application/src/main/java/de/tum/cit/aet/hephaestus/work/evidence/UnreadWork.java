package de.tum.cit.aet.hephaestus.work.evidence;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** What a pinned copy could not read. Only for staff who may read the step: never give it to the run or the session. */
public interface UnreadWork {
    /** The linked work of one part of the pin that the copy could not read. */
    List<SourceOperations.Unread> unread(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, String scope);
}
