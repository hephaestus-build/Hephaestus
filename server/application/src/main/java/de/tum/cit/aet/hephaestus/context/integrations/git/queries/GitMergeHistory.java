package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitHistory.Entry;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitMergeHistory {
    private final GitHistory history;

    public record Merge(
            RepositoryKey repository,
            String base,
            String head,
            @Nullable String landed,
            @Nullable String target) {}

    private enum Result {
        KEPT,
        SQUASHED,
        UNKNOWN
    }

    /** The caller owns the cursor. A null result ends the history. */
    @FunctionalInterface
    public interface Merges<E extends Exception> {
        @Nullable
        Merge next() throws E;
    }

    /** The caller supplies visible merges in descending order of merge time. */
    public <E extends Exception> Map<String, String> counts(Merges<E> merges) throws E {
        int known = 0;
        int squashed = 0;
        while (known < 10) {
            var merge = merges.next();
            if (merge == null) break;
            var result = classify(merge);
            if (result == Result.UNKNOWN) continue;
            known++;
            if (result == Result.SQUASHED) squashed++;
        }
        if (known == 0) return Map.of();
        return Map.of("recentMerges", Integer.toString(known), "recentSquashMerges", Integer.toString(squashed));
    }

    private Result classify(Merge merge) {
        var landed = merge.landed();
        var target = merge.target();
        if (landed == null && target == null) return Result.UNKNOWN;
        var commits = history.nonMergeCommits(merge.repository(), merge.base(), merge.head(), 1000);
        // A single commit looks the same after a squash and a rebase.
        if (commits == null || commits.size() < 2) return Result.UNKNOWN;
        if (landed == null) {
            // GitLab can fast-forward the target without recording a merge commit.
            return target != null && Boolean.TRUE.equals(history.reachable(merge.repository(), merge.head(), target))
                    ? Result.KEPT
                    : Result.UNKNOWN;
        }
        if (landed.equals(merge.head())
                || commits.stream().anyMatch(c -> c.sha().equals(landed))) return Result.KEPT;
        Entry result = history.commit(merge.repository(), landed);
        if (result == null) return Result.UNKNOWN;
        var parents = result.parentShas();
        if (parents.size() == 2) {
            return parents.contains(merge.head()) || commits.stream().anyMatch(c -> parents.contains(c.sha()))
                    ? Result.KEPT
                    : Result.SQUASHED;
        }
        if (parents.size() != 1 || result.headline().isBlank()) return Result.UNKNOWN;
        // A rebase changes the SHA but preserves the author date and subject.
        if (commits.stream()
                .anyMatch(c -> c.authoredAt().equals(result.authoredAt())
                        && c.headline().equals(result.headline()))) return Result.KEPT;
        return commits.stream().anyMatch(c -> c.headline().isBlank()) ? Result.UNKNOWN : Result.SQUASHED;
    }
}
