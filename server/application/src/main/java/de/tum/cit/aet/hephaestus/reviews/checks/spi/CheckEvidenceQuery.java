package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

@RawCheckAccess
public interface CheckEvidenceQuery {
    /**
     * Every citation of each loaded check and of its problems: evidence, open questions, example and problems.
     *
     * @return keyed by check id; a check without an id is absent
     */
    Map<UUID, List<JsonNode>> citations(long workspaceId, Collection<ReviewCheck> checks);

    /**
     * The citations of each check's problems alone, for a read that holds the check's recorded source kinds and not
     * its evidence.
     *
     * @return keyed by check id; a check without problems is absent
     */
    Map<UUID, List<JsonNode>> problemCitations(long workspaceId, Collection<UUID> checkIds);
}
