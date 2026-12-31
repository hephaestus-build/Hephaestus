package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes and reloads an issue in the processor's transaction. The atomic upsert also covers concurrent inserts
 * when there was no row to lock.
 */
@Component
@NamedInterface("spi")
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
public class IssueWriter {
    private final IssueRepository issues;

    @NamedInterface("spi")
    public record Snapshot(
            long nativeId,
            Repository repository,
            int number,
            String title,
            @Nullable String body,
            Issue.State state,
            @Nullable String nativeState,
            @Nullable String stateReason,
            @Nullable String htmlUrl,
            @Nullable Boolean locked,
            @Nullable Instant closedAt,
            @Nullable Integer commentsCount,
            Instant lastSyncAt,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Long authorId,
            @Nullable Long milestoneId,
            @Nullable Long issueTypeId) {}

    /** A refused write can still return a newer issue or a different issue at the same number. */
    @NamedInterface("spi")
    public record Result(Optional<Issue> stored, boolean applied) {}

    /** GitHub keeps the number even when two sources report different IDs. */
    public Result writeStableNumber(Snapshot issue) {
        return write(issue, /* sameItemOnly= */ false);
    }

    /** GitLab can reuse a deleted issue's number for a different issue. */
    public Result writeReusableNumber(Snapshot issue) {
        return write(issue, /* sameItemOnly= */ true);
    }

    private Result write(Snapshot issue, boolean sameItemOnly) {
        int written = issues.upsertCore(
                issue.nativeId(),
                issue.repository().getProviderId(),
                issue.number(),
                issue.title(),
                issue.body(),
                issue.state().name(),
                issue.stateReason(),
                issue.htmlUrl(),
                issue.locked(),
                issue.closedAt(),
                issue.commentsCount(),
                issue.lastSyncAt(),
                issue.createdAt(),
                issue.updatedAt(),
                issue.authorId(),
                issue.repository().getId(),
                issue.milestoneId(),
                issue.issueTypeId(),
                // Dependency and sub-issue sync own the parent and progress fields.
                null,
                null,
                null,
                null,
                sameItemOnly,
                issue.nativeState());

        // The native write clears the persistence context. Relationship updates need a managed issue.
        return new Result(issues.findByRepositoryIdAndNumber(issue.repository().getId(), issue.number()), written != 0);
    }
}
