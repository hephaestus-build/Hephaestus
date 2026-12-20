package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.practices.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemLineageRepository.ProblemStanding;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where cited problems stand now. A service and not a repository fragment: the review keys come from Practices, and a
 * fragment with a service dependency would fail every JPA test slice that loads {@link ProblemLineageRepository}.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "result", propagate = false)
public class ProblemStandings {
    private final ProblemStandingRepository standings;
    private final PracticeReviewDigest reviewDigests;

    /**
     * Where each of {@code problemIds} stands now. The newest lineage row whose problem has the cited problem's
     * identity, in the same practice, item and developer, says where it stands. A row's problem is its newer problem,
     * or the previous one when it is no longer present. Only rows of results that a comparison may use count: an item
     * review that is no trial, a result that was not outranked, and one that no person marked incorrect. Only results
     * of reviews with the cited problem's review's team, or with no team when it has none, count: a team's results
     * never decide a thread outside the team, and others' results never decide a team's (ADR 0167 decision 3). A
     * problem without an identity, one that no row names, or one whose own result a person marked incorrect has no
     * standing.
     */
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
