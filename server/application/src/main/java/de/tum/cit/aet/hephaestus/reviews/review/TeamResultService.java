package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.work.contract.SubmittedTeamItems;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.util.Collection;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TeamResultService implements TeamResults {
    private final TeamResultRepository links;

    private final SubmittedTeamItems versions;

    @Override
    public void link(long workspaceId, UUID teamId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return;
        var candidates = links.candidates(workspaceId, teamId, resultIds);
        if (candidates.isEmpty()) return;
        var submitted = versions.ofTeam(
                workspaceId,
                teamId,
                candidates.stream().map(TeamResultService::versionId).collect(Collectors.toUnmodifiableSet()));
        for (var row : candidates) {
            if (!Long.valueOf(row.getItemId()).equals(submitted.get(versionId(row))))
                throw new IllegalStateException("The version does not belong to the team's item.");
        }
        links.link(
                workspaceId,
                teamId,
                candidates.stream()
                        .map(TeamResultRepository.Candidate::getResultId)
                        .toList());
    }

    private static UUID versionId(TeamResultRepository.Candidate row) {
        var ref = SubmittedVersions.Ref.of(row.getItemId(), row.getVersion());
        if (ref == null) throw new IllegalStateException("The result has no submitted version.");
        return ref.versionId();
    }
}
