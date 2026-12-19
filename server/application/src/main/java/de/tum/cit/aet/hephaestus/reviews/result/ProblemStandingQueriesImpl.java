package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.practices.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemLineageRepository.ProblemStanding;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProblemStandingQueriesImpl implements ProblemStandingQueries {
    private final ProblemStandingRepository standings;
    private final PracticeReviewDigest reviewDigests;

    @Override
    public List<ProblemStanding> findStanding(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return List.of();
        var keys = reviewDigests.keysOf(workspaceId, standings.findPracticeIdsOfProblems(workspaceId, problemIds));
        var versionIds = new ArrayList<Long>();
        var reviewKeys = new ArrayList<Long>();
        keys.keyOfVersion().forEach((version, key) -> {
            versionIds.add(version);
            reviewKeys.add(key);
        });
        return standings.findStandingByReviewKeys(
                workspaceId, problemIds, versionIds.toArray(Long[]::new), reviewKeys.toArray(Long[]::new));
    }
}
