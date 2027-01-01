package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemIdentityQuery;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProblemIdentities implements ProblemIdentityQuery {
    private final ProblemRepository problems;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> identities(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        return problems.findByWorkspaceIdAndIdIn(workspaceId, problemIds).stream()
                .collect(Collectors.toUnmodifiableMap(Problem::getId, Problem::getKey));
    }
}
