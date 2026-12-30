package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ScmActingItems implements ActingItems {
    private final ScmItemQueryRepository queries;

    @Override
    public Optional<Long> of(long workspaceId, long itemId) {
        var acting = queries.acting(workspaceId, itemId, ScmItemEvents.REPOSITORY.value());
        // Work outside a repository, or in one that no connection reaches now, has no other import to choose.
        if (acting.isEmpty()) return Optional.of(itemId);
        var row = acting.orElseThrow();
        return row.getItself() ? Optional.of(itemId) : Optional.ofNullable(row.getActingItemId());
    }

    @Override
    public Map<Long, Long> replacedRepositories(long workspaceId) {
        return queries.replacedRepositories(workspaceId, ScmItemEvents.REPOSITORY.value()).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ScmItemQueryRepository.ReplacedRow::getItemId,
                        ScmItemQueryRepository.ReplacedRow::getActingItemId));
    }
}
