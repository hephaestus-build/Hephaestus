package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemResults;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProblemResultQuery implements ProblemResults {

    private final ProblemResultRepository problems;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, UUID> resultsOf(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        return problems.findIn(workspaceId, problemIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ProblemResultRepository.Row::problemId, ProblemResultRepository.Row::resultId));
    }
}
