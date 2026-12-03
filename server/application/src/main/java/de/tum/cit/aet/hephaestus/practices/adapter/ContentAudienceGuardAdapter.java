package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReader;
import de.tum.cit.aet.hephaestus.practices.adapter.ContentAudienceGuardRepository.TeamObservation;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import java.util.Collection;
import java.util.HashMap;
import java.util.Optional;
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

    @Override
    public Optional<TeamReader> teamReader(long workspaceId, UUID teamId, long accountId) {
        if (teams.isCurrentMember(workspaceId, teamId, accountId)) {
            return workspaceMembers.isActiveMember(workspaceId, accountId)
                    ? Optional.of(TeamReader.MEMBER)
                    : Optional.empty();
        }
        return workspaceMembers.isAdministrator(workspaceId, accountId) && teams.isStandingTeam(workspaceId, teamId)
                ? Optional.of(TeamReader.STAFF)
                : Optional.empty();
    }

    @Override
    public Set<UUID> readableTeams(long workspaceId, long accountId) {
        if (workspaceMembers.isAdministrator(workspaceId, accountId)) return teams.standingTeams(workspaceId);
        if (!workspaceMembers.isActiveMember(workspaceId, accountId)) return Set.of();
        return teams.currentTeams(workspaceId, accountId);
    }

    @Override
    public boolean mayReadReview(long workspaceId, UUID reviewId, long accountId) {
        return reviews.findTeamOfReview(workspaceId, reviewId, ReviewAudience.TEAM)
                .filter(team -> mayReadTeam(workspaceId, team, accountId))
                .isPresent();
    }

    @Override
    public Set<UUID> readableObservations(long workspaceId, Collection<UUID> resultIds, long accountId) {
        if (resultIds.isEmpty()) return Set.of();
        var readable = new HashMap<UUID, Boolean>();
        return reviews.findTeamObservations(workspaceId, Set.copyOf(resultIds), ReviewAudience.TEAM).stream()
                .filter(observation -> readable.computeIfAbsent(
                        observation.teamId(), team -> mayReadTeam(workspaceId, team, accountId)))
                .map(TeamObservation::resultId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Set<UUID> addressedInOwnExport(long workspaceId, Collection<UUID> resultIds, long accountId) {
        if (resultIds.isEmpty()) return Set.of();
        return Set.copyOf(reviews.findTeamObservationsAddressedTo(
                workspaceId, Set.copyOf(resultIds), accountId, ReviewAudience.TEAM));
    }
}
