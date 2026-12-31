package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import static de.tum.cit.aet.hephaestus.work.scm.domain.common.PostgresStringUtils.sanitize;

import de.tum.cit.aet.hephaestus.work.integrations.github.issue.Issue;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Store the scalar change and reload the row in the same transaction as the caller's relationship updates. */
@Component
@NamedInterface("spi")
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor
public class PullRequestWriter {
    private final PullRequestRepository pullRequests;

    @NamedInterface("spi")
    public record Snapshot(
            Identity identity,
            @Nullable String title,
            @Nullable String body,
            Issue.State state,
            @Nullable String nativeState,
            @Nullable String htmlUrl,
            @Nullable Boolean locked,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant closedAt,
            @Nullable Long authorId,
            @Nullable Long milestoneId,
            boolean draft,
            Merge merge,
            Revision revision,
            Counts counts,
            Readiness readiness,
            Instant lastSyncAt) {}

    @NamedInterface("spi")
    public record Identity(Repository repository, long nativeId, int number) {}

    @NamedInterface("spi")
    public record Merge(
            boolean merged,
            @Nullable Instant at,
            @Nullable Long mergedById,
            @Nullable String commitSha) {}

    @NamedInterface("spi")
    public record Revision(
            @Nullable String headRefName,
            @Nullable String baseRefName,
            @Nullable String headRefOid,
            @Nullable String baseRefOid) {}

    /**
     * An omitted count preserves the stored value, and a reported zero replaces it. All counts but the comments belong
     * to one diff: a write with another head or target that omits one of them makes them unknown
     * ({@link PullRequest#countsKnown}).
     */
    @NamedInterface("spi")
    public record Counts(
            @Nullable Integer comments,
            @Nullable Integer commits,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles) {
        public static final Counts OMITTED = new Counts(null, null, null, null, null);
    }

    @NamedInterface("spi")
    public record Readiness(
            @Nullable ReviewDecision decision,
            @Nullable MergeStateStatus status,
            @Nullable Boolean mergeable) {
        public static final Readiness OMITTED = new Readiness(null, null, null);
    }

    /** The row at the number, even when a newer version or another item prevented the write. */
    @NamedInterface("spi")
    public record Result(PullRequest stored, boolean applied) {}

    /** GitHub keeps the number when an issue becomes a pull request. */
    public Result writeStableNumber(Snapshot change) {
        return write(change, /* sameItemOnly= */ false);
    }

    /** GitLab can assign a deleted merge request's number to a different item. */
    public Result writeReusableNumber(Snapshot change) {
        return write(change, /* sameItemOnly= */ true);
    }

    /** The upsert clears the persistence context. Reload even on refusal to see a concurrent insert. */
    private Result write(Snapshot change, boolean sameItemOnly) {
        var identity = change.identity();
        var counts = change.counts();
        var merge = change.merge();
        var readiness = change.readiness();
        var revision = change.revision();
        int written = pullRequests.upsertCore(
                identity.nativeId(),
                identity.repository().getProviderId(),
                identity.number(),
                Objects.requireNonNullElse(sanitize(change.title()), ""),
                sanitize(change.body()),
                change.state().name(),
                null, // Only issues have a state reason.
                change.htmlUrl(),
                change.locked(),
                change.closedAt(),
                counts.comments(),
                change.lastSyncAt(),
                change.createdAt(),
                change.updatedAt(),
                change.authorId(),
                identity.repository().getId(),
                change.milestoneId(),
                merge.at(),
                change.draft(),
                merge.merged(),
                counts.commits(),
                counts.additions(),
                counts.deletions(),
                counts.changedFiles(),
                readiness.decision() != null ? readiness.decision().name() : null,
                readiness.status() != null ? readiness.status().name() : null,
                readiness.mergeable(),
                revision.headRefName(),
                revision.baseRefName(),
                revision.headRefOid(),
                revision.baseRefOid(),
                merge.mergedById(),
                merge.commitSha(),
                sameItemOnly,
                change.nativeState());
        PullRequest stored = pullRequests
                .findByRepositoryIdAndNumber(identity.repository().getId(), identity.number())
                .orElseThrow(() -> new IllegalStateException("PullRequest not found after upsert: repositoryId="
                        + identity.repository().getId()
                        + ", number="
                        + identity.number()));
        return new Result(stored, written != 0);
    }
}
