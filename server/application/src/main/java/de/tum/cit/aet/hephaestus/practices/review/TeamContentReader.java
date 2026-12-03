package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.practices.review.ReviewContentStates.SubmittedReview;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/** Resolves the team's audience and submitted version state once for each workspace and reader in a request. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamContentReader {
    private final TeamReaders readers;
    private final ReviewRepository reviews;
    private final ReviewContentStates states;

    public TeamContent read(long workspaceId) {
        var reader = SecurityUtils.getCurrentAccountId();
        if (reader.isEmpty()) return TeamContent.NONE;
        var request = RequestContextHolder.getRequestAttributes();
        if (request == null) return compute(workspaceId);

        String key = TeamContentReader.class.getName() + "." + workspaceId + "." + reader.orElseThrow();
        if (request.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof TeamContent cached) return cached;
        var content = compute(workspaceId);
        request.setAttribute(key, content, RequestAttributes.SCOPE_REQUEST);
        return content;
    }

    private TeamContent compute(long workspaceId) {
        var teams = readers.readableTeams(workspaceId);
        if (teams.isEmpty()) return TeamContent.NONE;
        var candidates = reviews.findSubmittedTeamReviewsWithResults(workspaceId, TeamReaders.parameter(teams));
        if (candidates.isEmpty()) return new TeamContent(teams, Set.of(), Set.of());
        var submitted = candidates.stream()
                .map(row -> new SubmittedReview(row.getId(), row.getItemId(), row.getItemVersion()))
                .toList();
        var ids = submitted.stream().map(SubmittedReview::id).collect(Collectors.toSet());
        return new TeamContent(teams, ids, states.unavailableOf(workspaceId, submitted));
    }
}
