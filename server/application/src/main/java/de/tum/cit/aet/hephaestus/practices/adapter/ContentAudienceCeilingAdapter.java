package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceCeiling;
import de.tum.cit.aet.hephaestus.integration.core.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.practices.adapter.ContentAudienceCeilingRepository.TeamObservation;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The one implementation of the content audience ceiling: practices owns the review, its results and its seal. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ContentAudienceCeilingAdapter implements ContentAudienceCeiling {
    private final ContentAudienceCeilingRepository ceilings;
    private final ProjectTeamMembership teams;
    private final Clock clock;

    @Override
    public boolean mayReadReview(long workspaceId, UUID reviewId, long accountId) {
        var review = ceilings.findTeamReview(workspaceId, reviewId, ReviewAudience.TEAM);
        if (review.isEmpty()) return false;
        var team = review.orElseThrow();
        var sealedAt = team.sealedAt();
        var completedAt = team.completedAt();
        // Before a seal or a close, the read stands in: a later seal can only exclude more members.
        Instant ceiling = sealedAt != null ? sealedAt : completedAt != null ? completedAt : clock.instant();
        return joinedBy(teams.currentMembershipStart(workspaceId, team.teamId(), accountId), ceiling);
    }

    @Override
    public Set<UUID> readableObservations(long workspaceId, Collection<UUID> resultIds, long accountId) {
        if (resultIds.isEmpty()) return Set.of();
        var starts = new HashMap<UUID, Optional<Instant>>();
        return ceilings.findTeamObservations(workspaceId, Set.copyOf(resultIds), ReviewAudience.TEAM).stream()
                .filter(observation -> joinedBy(
                        starts.computeIfAbsent(
                                observation.teamId(),
                                team -> teams.currentMembershipStart(workspaceId, team, accountId)),
                        observation.recordedAt()))
                .map(TeamObservation::resultId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Set<UUID> addressedInOwnExport(long workspaceId, Collection<UUID> resultIds, long accountId) {
        if (resultIds.isEmpty()) return Set.of();
        return Set.copyOf(ceilings.findTeamObservationsAddressedTo(
                workspaceId, Set.copyOf(resultIds), accountId, ReviewAudience.TEAM));
    }

    private static boolean joinedBy(Optional<Instant> membershipStart, Instant ceiling) {
        return membershipStart.filter(start -> !start.isAfter(ceiling)).isPresent();
    }
}
