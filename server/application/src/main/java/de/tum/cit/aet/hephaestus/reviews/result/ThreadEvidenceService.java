package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemStates;
import java.util.ArrayList;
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
    private final ProblemRecords problems;

    @Override
    public Optional<Owner> owner(long workspaceId, UUID resultId) {
        // The lookup by id can be answered from the persistence context; a lookup scoped to the workspace would issue
        // other SQL. The workspace check follows it at once.
        return results.findById(resultId)
                .filter(row -> row.getWorkspaceId() == workspaceId)
                .map(row -> new Owner(row.getAboutAccountId(), row.getItemId()));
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
    public List<Standing> standing(long workspaceId, Collection<UUID> problemIds) {
        var standings = new ArrayList<Standing>();
        problems.placed(workspaceId, problemIds)
                .forEach((problem, sightings) -> ProblemStates.deciding(sightings)
                        .ifPresent(deciding -> standings.add(new Standing(
                                problem, ProblemStates.of(sightings).orElseThrow(), deciding.resultId()))));
        return standings;
    }
}
