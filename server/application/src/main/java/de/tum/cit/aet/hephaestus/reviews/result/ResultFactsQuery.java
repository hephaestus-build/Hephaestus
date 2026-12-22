package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
public class ResultFactsQuery {
    private final ResultRepository results;

    /** The workspace's results among {@code ids}, in one read and in no order. */
    public List<ResultFacts> facts(long workspaceId, Collection<UUID> ids) {
        return results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .map(Result::facts)
                .toList();
    }

    /** The results among {@code ids} that Practice reviews shows to staff; it never shows a personal one. */
    public Set<UUID> readableByStaff(long workspaceId, Collection<UUID> ids, TeamContent content) {
        if (ids.isEmpty()) return Set.of();
        return Set.copyOf(results.findIdsForStaff(
                workspaceId, ids.toArray(UUID[]::new), content.teamsParameter(), content.endedReviewsParameter()));
    }
}
