package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Sighting;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.StoredResults;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The facts of the results that another module's rows name. {@link #facts} decides neither the audience nor the use of
 * their sources: the caller asks {@link ResultVisibilityPolicy} before it shows any, and a staff read asks
 * {@link #readableByStaff} too.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
@NamedInterface(name = "result", propagate = false)
public class ResultFactsQuery implements StoredResults {
    private final ResultRepository results;
    private final SightingRepository sightings;

    /** The workspace's results among {@code ids}, in one read and in no order. */
    public List<ResultFacts> facts(long workspaceId, Collection<UUID> ids) {
        return results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .map(Result::facts)
                .toList();
    }

    @Override
    public Set<UUID> keepingWords(long workspaceId, Collection<UUID> ids) {
        return results.findIdsWithWords(workspaceId, ids.toArray(UUID[]::new));
    }

    /**
     * The IDs of every problem that each of the results saw, in the order of the result. A result that saw none is
     * absent. A problem has the same ID in each result that saw it.
     */
    public Map<UUID, List<UUID>> problemIds(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        return sightings.findSeen(workspaceId, resultIds).stream()
                .collect(Collectors.groupingBy(
                        Sighting::getResultId, Collectors.mapping(Sighting::getProblemId, Collectors.toList())));
    }

    /** The results among {@code ids} that Practice reviews shows to staff; it never shows a personal one. */
    public Set<UUID> readableByStaff(long workspaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        return Set.copyOf(results.findIdsForStaff(workspaceId, ids.toArray(UUID[]::new)));
    }
}
