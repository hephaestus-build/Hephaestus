package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemStates;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ThreadEvidenceService implements ThreadEvidence {
    private final CheckRepository checks;
    private final ProblemRecords problems;

    @Override
    public List<CheckFacts> basis(long workspaceId, UUID feedbackId) {
        return checks.findBasisOfFeedback(workspaceId, feedbackId).stream()
                .map(ReviewCheck::facts)
                .toList();
    }

    @Override
    public List<CheckFacts> deciding(long workspaceId, Collection<UUID> checkIds) {
        return checks.findByWorkspaceIdAndIdIn(workspaceId, checkIds).stream()
                .map(ReviewCheck::facts)
                .toList();
    }

    @Override
    public List<Standing> standing(long workspaceId, Collection<UUID> problemIds) {
        var standings = new ArrayList<Standing>();
        problems.placed(workspaceId, problemIds)
                .forEach((problem, findings) -> ProblemStates.deciding(findings)
                        .ifPresent(deciding -> standings.add(new Standing(
                                problem, ProblemStates.of(findings).orElseThrow(), deciding.checkId()))));
        return standings;
    }
}
