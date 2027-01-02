package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The quotes of checks as an authorization reads them: each {@link Evidence} row in the shape of its citation. */
@Service
@RequiredArgsConstructor
public class CheckEvidenceQueryService implements CheckEvidenceQuery {
    private final EvidenceRepository evidence;
    private final JsonMapper json;

    @Override
    public Map<UUID, List<JsonNode>> citations(long workspaceId, Collection<ReviewCheck> checks) {
        var ids = checks.stream()
                .filter(check -> check.getId() != null)
                .map(ReviewCheck::getId)
                .distinct()
                .toList();
        if (ids.isEmpty()) return Map.of();
        var citations = new HashMap<UUID, List<JsonNode>>();
        ids.forEach(id -> citations.put(id, new ArrayList<>()));
        // The order of the rows is the order of a check: its own quotes, its questions, its example, its problems.
        for (var quote : evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspaceId, ids))
            Objects.requireNonNull(citations.get(quote.getCheckId())).add(citation(quote));
        return Map.copyOf(citations);
    }

    @Override
    public Map<UUID, List<JsonNode>> problemCitations(long workspaceId, Collection<UUID> checkIds) {
        if (checkIds.isEmpty()) return Map.of();
        var citations = new HashMap<UUID, List<JsonNode>>();
        for (var quote : evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(workspaceId, checkIds))
            if (quote.getProblemId() != null)
                citations
                        .computeIfAbsent(quote.getCheckId(), id -> new ArrayList<>())
                        .add(citation(quote));
        return Map.copyOf(citations);
    }

    /**
     * A quote whose text ended keeps only its source. The check still rests on that source, so a check of the sources
     * reads it, and it is no verified citation, so nothing new is sent on it.
     */
    private JsonNode citation(Evidence quote) {
        return quote.getQuote() == null
                ? json.createObjectNode().put("sourceKind", quote.getSource())
                : json.valueToTree(CheckProofMapper.citation(quote));
    }
}
