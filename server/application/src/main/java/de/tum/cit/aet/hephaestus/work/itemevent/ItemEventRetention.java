package de.tum.cit.aet.hephaestus.work.itemevent;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import de.tum.cit.aet.hephaestus.work.contract.ReferencedEvents;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository.RetentionCandidate;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ItemEventRetention {
    // Each event ID binds a parameter in the reference, lock and delete queries.
    private static final int MAX_PAGE_SIZE = 1_000;

    private final ItemEventRepository events;
    private final ReferencedEvents references;
    private final ItemEventTiming timing;
    private final TransactionTemplate transactions;

    void retire(Instant now) {
        int limit = timing.sweepBatchSize();
        transactions.executeWithoutResult(status -> events.forgetExpiredEvidence(now, limit));
        deleteExpired(now.minus(timing.historyFor()), limit);
    }

    void deleteExpired(Instant before, int limit) {
        Page page = new Page(null, 0);
        while (page.deleted() < limit) {
            var previous = page;
            page = Objects.requireNonNull(transactions.execute(status -> deletePage(before, limit, previous)));
            if (page.last() == null) return;
        }
    }

    private record Page(@Nullable RetentionCandidate last, int deleted) {}

    private Page deletePage(Instant before, int limit, Page previous) {
        int pageSize = Math.min(limit, MAX_PAGE_SIZE);
        var last = previous.last();
        var rows = events.expiredPage(
                before, last == null ? null : last.getOccurredAt(), last == null ? null : last.getId(), pageSize);
        var byWorkspace = rows.stream()
                .collect(Collectors.groupingBy(
                        RetentionCandidate::getWorkspaceId,
                        Collectors.mapping(RetentionCandidate::getId, Collectors.toSet())));
        // A review can keep its event for years. Avoid locking those events on every sweep.
        // FOR UPDATE skips a concurrent writer's KEY SHARE. A new statement after the lock sees
        // a review that committed between the first check and the lock at READ COMMITTED.
        var deletable = new HashSet<UUID>();
        byWorkspace.forEach((workspace, ids) -> {
            ids.removeAll(references.referenced(workspace, ids));
            if (ids.isEmpty()) return;
            var locked = new HashSet<>(events.lockExpired(workspace, before, ids));
            if (locked.isEmpty()) return;
            locked.removeAll(references.referenced(workspace, locked));
            deletable.addAll(locked);
        });

        // Event IDs are primary keys. Take the oldest unreferenced events across all workspaces first.
        var expired = rows.stream()
                .filter(row -> deletable.contains(row.getId()))
                .limit(limit - previous.deleted())
                .collect(Collectors.groupingBy(
                        RetentionCandidate::getWorkspaceId,
                        Collectors.mapping(RetentionCandidate::getId, Collectors.toList())));
        int deleted = previous.deleted();
        for (var entry : expired.entrySet()) deleted += events.deleteExpired(entry.getKey(), before, entry.getValue());
        return new Page(rows.size() == pageSize ? rows.getLast() : null, deleted);
    }
}
