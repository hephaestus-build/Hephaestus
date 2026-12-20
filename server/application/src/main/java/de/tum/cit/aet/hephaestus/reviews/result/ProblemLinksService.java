package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProblemLinksService implements ProblemLinks {
    private final ProblemRepository problems;

    @Override
    public Map<UUID, UUID> parents(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        return problems.findByWorkspaceIdAndIdIn(workspaceId, problemIds).stream()
                .collect(Collectors.toUnmodifiableMap(Problem::getId, Problem::getResultId));
    }
}
