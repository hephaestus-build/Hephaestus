package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.DeliveryResult;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

@RawObservationAccess
public interface ResultEvidenceQuery {
    /**
     * Every citation of each result and of its problems: evidence, open questions, example and problems.
     *
     * @return keyed by result id; a result without an id is absent
     */
    Map<UUID, List<JsonNode>> citations(long workspaceId, Collection<DeliveryResult> results);

    /**
     * The citations of each result's problems alone, for a read that holds the result's recorded source kinds and not
     * its evidence.
     *
     * @return keyed by result id; a result without problems is absent
     */
    Map<UUID, List<JsonNode>> problemCitations(long workspaceId, Collection<UUID> resultIds);
}
