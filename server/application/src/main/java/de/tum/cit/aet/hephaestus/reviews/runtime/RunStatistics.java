package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Bind the owner for the assignment tables, including reads from a personal transaction. */
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
public class RunStatistics {
    public record Active(
            UUID run,
            UUID review,
            long item,
            boolean waiting,
            Instant since,
            @Nullable Instant until) {
        public Instant due() {
            return until != null && until.isAfter(since) ? until : since;
        }
    }

    public record Count(UUID review, String status, long total) {}

    public record Timing(
            UUID review,
            Instant queuedAt,
            @Nullable Instant start,
            @Nullable Instant end,
            @Nullable Instant waitingSince,
            @Nullable Long modelMillis) {}

    private final ReviewRequestTransactions transactions;
    private final RunHistoryRepository history;

    public long stalled(long workspace, Instant now) {
        return activeRuns(workspace).stream()
                .filter(row -> ageSeconds(row, now) > 1800)
                .count();
    }

    static long ageSeconds(Active row, Instant now) {
        return Math.max(0, now.getEpochSecond() - row.due().getEpochSecond());
    }

    public List<Active> activeRuns(long workspaceId) {
        return transactions.readOfWorkspace(workspaceId, () -> history.active(workspaceId));
    }

    public List<Count> runCounts(long workspaceId, Collection<UUID> reviews) {
        return transactions.readOfWorkspace(
                workspaceId, () -> history.counts(workspaceId, reviews.toArray(UUID[]::new)));
    }

    public List<Timing> runTimes(long workspaceId, List<UUID> reviews) {
        if (reviews.isEmpty()) return List.of();
        return transactions.readOfWorkspace(
                workspaceId, () -> history.times(workspaceId, reviews.toArray(UUID[]::new)));
    }

    public long finishedRuns(long workspaceId, Instant from, Instant to) {
        return transactions.readOfWorkspace(workspaceId, () -> history.finished(workspaceId, from, to));
    }

    public Set<UUID> activeRunsOf(long workspaceId, UUID review) {
        return transactions.writeOfWorkspace(workspaceId, () -> history.activeOf(workspaceId, review));
    }
}
