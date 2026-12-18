package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.practices.adapter.ContentAudienceGuardRepository.TeamObservation;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.util.Collection;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The one implementation of the content audience guard: practices owns the review and its results. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ContentAudienceGuardAdapter implements ContentAudienceGuard {
    private final ContentAudienceGuardRepository reviews;
    private final ProjectTeamMembership teams;
    private final AccountMembershipQuery workspaceMembers;
    private final WorkspaceQueries workspaces;

    // Each read asks team mentoring last, once the reader would read something: a reader outside every team costs
    // no extra statement.
    @Override
    public boolean mayReadTeam(long workspaceId, UUID teamId, long accountId) {
        return inTeam(workspaceId, teamId, accountId) && teamMentoring(workspaceId);
    }

    @Override
    public Set<UUID> readableTeams(long workspaceId, long accountId) {
        if (!workspaceMembers.isActiveMember(workspaceId, accountId)) return Set.of();
        var current = teams.currentTeams(workspaceId, accountId);
        return current.isEmpty() || teamMentoring(workspaceId) ? current : Set.of();
    }

    @Override
    public boolean mayReadReview(long workspaceId, UUID reviewId, long accountId) {
        return inAudienceForOwnWords(workspaceId, reviewId, accountId) && teamMentoring(workspaceId);
    }

    @Override
    public Set<UUID> readableObservations(long workspaceId, Collection<UUID> resultIds, long accountId) {
        if (resultIds.isEmpty()) return Set.of();
        var readable = new HashMap<UUID, Boolean>();
        var found = reviews.findTeamObservations(workspaceId, Set.copyOf(resultIds), ReviewAudience.TEAM).stream()
                .filter(observation ->
                        readable.computeIfAbsent(observation.teamId(), team -> inTeam(workspaceId, team, accountId)))
                .map(TeamObservation::resultId)
                .collect(Collectors.toUnmodifiableSet());
        return found.isEmpty() || teamMentoring(workspaceId) ? found : Set.of();
    }

    @Override
    public boolean inAudienceForOwnWords(long workspaceId, UUID reviewId, long accountId) {
        return reviews.findTeamOfReview(workspaceId, reviewId, ReviewAudience.TEAM)
                .filter(team -> inTeam(workspaceId, team, accountId))
                .isPresent();
    }

    @Override
    public Set<UUID> addressedInOwnExport(long workspaceId, Collection<UUID> resultIds, long accountId) {
        if (resultIds.isEmpty()) return Set.of();
        return Set.copyOf(reviews.findTeamObservationsAddressedTo(
                workspaceId, Set.copyOf(resultIds), accountId, ReviewAudience.TEAM));
    }

    private boolean inTeam(long workspaceId, UUID teamId, long accountId) {
        return workspaceMembers.isActiveMember(workspaceId, accountId)
                && teams.isCurrentMember(workspaceId, teamId, accountId);
    }

    /**
     * Read at each call, with no cache, so a toggle holds from the next request. The setting itself, not the team AI
     * rule that follows it: that rule answers whether a model reads team work, and this one whether a member does.
     */
    private boolean teamMentoring(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.features().teamMentorEnabled())
                .orElse(false);
    }
}
