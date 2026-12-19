package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ChoiceProblems;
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
class ChoiceProblemQuery implements ChoiceProblems {

    private final ChoiceProblemRepository problems;

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Evidence> findIn(long workspaceId, Collection<UUID> problemIds) {
        if (problemIds.isEmpty()) return Map.of();
        return problems.findIn(workspaceId, problemIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ChoiceProblemRepository.Row::problemId, row -> new Evidence(row.resultId(), row.practiceId())));
    }
}
