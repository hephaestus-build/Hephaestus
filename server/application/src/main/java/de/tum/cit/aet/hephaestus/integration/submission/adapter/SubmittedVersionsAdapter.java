package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository.VersionItem;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SubmittedVersionsAdapter implements SubmittedVersions {
    private final TeamItemVersionRepository versions;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public State hold(long workspaceId, Ref ref) {
        // The lock is its own statement: a read joined to it could answer from a snapshot taken before the wait.
        versions.lockForShare(workspaceId, ref.versionId());
        return read(workspaceId, List.of(ref)).getOrDefault(ref, State.UNKNOWN);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAll(long workspaceId, UUID teamId, Collection<UUID> versionIds) {
        if (!versionIds.isEmpty()) versions.lockOfTeamForShare(workspaceId, teamId, versionIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWorkspace(long workspaceId) {
        versions.lockWorkspace(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, State> states(long workspaceId, Collection<Ref> refs) {
        return read(workspaceId, refs);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> submittedBy(long accountId) {
        return versions.findIdsSubmittedBy(accountId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Long> itemsOf(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return versions.findItems(workspaceId, Set.copyOf(versionIds)).stream()
                .collect(Collectors.toUnmodifiableMap(VersionItem::getVersionId, VersionItem::getItemId));
    }

    private Map<Ref, State> read(long workspaceId, Collection<Ref> refs) {
        if (refs.isEmpty()) return Map.of();
        var standing = new HashSet<>(versions.findStandingItemIds(
                workspaceId, refs.stream().map(Ref::teamItemId).distinct().toList()));
        var found = versions
                .findEnds(
                        workspaceId,
                        refs.stream().map(Ref::versionId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(TeamItemVersionRepository.VersionEnd::getVersionId, Function.identity()));
        return refs.stream().distinct().collect(Collectors.toMap(Function.identity(), ref -> {
            if (!standing.contains(ref.teamItemId())) return State.ENDED;
            var version = found.get(ref.versionId());
            if (version == null || version.getItemId() != ref.teamItemId()) return State.UNKNOWN;
            return version.getEnded() ? State.ENDED : State.AVAILABLE;
        }));
    }
}
