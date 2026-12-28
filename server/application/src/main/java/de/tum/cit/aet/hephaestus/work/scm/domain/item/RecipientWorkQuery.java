package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecipientWorkQuery implements RecipientWork {
    private final ScmItemQueryRepository items;
    private final RepositoryReadAccess access;

    @Override
    public Facts read(long workspaceId, long accountId, Collection<Long> itemIds) {
        if (itemIds.isEmpty()) return new Facts(Set.of(), Map.of());
        var rows = items.recipientWork(workspaceId, itemIds);
        var repositories = rows.stream()
                .map(ScmItemQueryRepository.RecipientRow::getRepositoryId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var allowed = repositories.isEmpty()
                ? Set.<Long>of()
                : access.confirmedForAll(workspaceId, repositories, () -> List.of(accountId));
        Set<Long> readable = new HashSet<>();
        Map<Long, Instant> finished = new HashMap<>();
        for (var row : rows) {
            var repository = row.getRepositoryId();
            if (row.getScm() && (repository == null || !allowed.contains(repository))) continue;
            readable.add(row.getId());
            var at = row.getFinishedAt();
            if (at != null) finished.put(row.getId(), at);
        }
        return new Facts(Set.copyOf(readable), Map.copyOf(finished));
    }
}
