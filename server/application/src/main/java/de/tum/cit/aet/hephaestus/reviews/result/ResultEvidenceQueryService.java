package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.DeliveryResult;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
public class ResultEvidenceQueryService implements ResultEvidenceQuery {
    private final ProblemRepository problems;

    @Override
    public Map<UUID, List<JsonNode>> citations(long workspaceId, Collection<DeliveryResult> results) {
        var identified =
                results.stream().filter(result -> result.facts().id() != null).toList();
        if (identified.isEmpty()) return Map.of();
        Map<UUID, List<Problem>> problemsByResult = problems
                .findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspaceId,
                        identified.stream().map(result -> result.facts().id()).toList())
                .stream()
                .collect(Collectors.groupingBy(Problem::getResultId));
        var citations = new HashMap<UUID, List<JsonNode>>();
        for (var result : identified) {
            UUID id = result.facts().id();
            citations.put(id, ResultCitations.all(result, problemsByResult.getOrDefault(id, List.of())));
        }
        return Map.copyOf(citations);
    }

    @Override
    public Map<UUID, List<JsonNode>> problemCitations(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        var citations = new HashMap<UUID, List<JsonNode>>();
        for (var problem : problems.findCitations(workspaceId, List.copyOf(resultIds)))
            problem.citations()
                    .forEach(citation -> citations
                            .computeIfAbsent(problem.resultId(), id -> new ArrayList<>())
                            .add(citation));
        return Map.copyOf(citations);
    }
}
