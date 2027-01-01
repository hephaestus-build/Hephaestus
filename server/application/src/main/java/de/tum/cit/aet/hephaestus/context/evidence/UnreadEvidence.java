package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * What a copy could not read, for staff who may read the step. It is apart from {@link PinnedEvidence}, which answers
 * the runtime and the models: a reference can say that work exists which the reader may not know.
 */
public interface UnreadEvidence {
    /** The linked work that the copy could not read. The caller has checked that the reader is staff. */
    List<SourceOperations.Unread> unread(
            PinnedSources.Access access, UUID reviewId, UUID runId, JsonNode pin, String scope);
}
