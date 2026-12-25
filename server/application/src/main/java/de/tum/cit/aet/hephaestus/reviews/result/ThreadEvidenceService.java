package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ThreadEvidenceService implements ThreadEvidence {
    private final ResultRepository results;
    private final ProblemLineageRepository lineage;
    private final ProblemStandings standings;

    @Override
    public Optional<Owner> owner(long workspaceId, UUID resultId) {
        // The lookup by id can be answered from the persistence context; a lookup scoped to the workspace would issue
        // other SQL. The workspace check follows it at once.
        return results.findById(resultId)
                .filter(row -> row.getWorkspaceId() == workspaceId)
                .map(row -> new Owner(row.getDeveloperId(), row.getItemId()));
    }

    @Override
    public List<ResultFacts> basis(long workspaceId, UUID feedbackId) {
        return results.findBasisOfFeedback(workspaceId, feedbackId).stream()
                .map(Result::facts)
                .toList();
    }

    @Override
    public List<ResultFacts> deciding(long workspaceId, Collection<UUID> resultIds) {
        return results.findByWorkspaceIdAndIdIn(workspaceId, resultIds).stream()
                .map(Result::facts)
                .toList();
    }

    @Override
    public boolean namesAny(long workspaceId, UUID resultId, Collection<UUID> problemIds) {
        return lineage.namesAny(workspaceId, resultId, problemIds);
    }

    @Override
    public List<Standing> standing(long workspaceId, Collection<UUID> problemIds) {
        return standings.findStanding(workspaceId, problemIds).stream()
                .map(row ->
                        new Standing(row.getProblemId(), row.getResultId(), row.getComparison(), row.getUnchained()))
                .toList();
    }
}
