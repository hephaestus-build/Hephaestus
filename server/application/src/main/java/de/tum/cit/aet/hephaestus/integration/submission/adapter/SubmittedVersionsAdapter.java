package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SubmittedVersionsAdapter implements SubmittedVersions {
    private final TeamItemVersionRepository versions;

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, State> states(long workspaceId, Collection<Ref> refs) {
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
