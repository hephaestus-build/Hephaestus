package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest;

import static de.tum.cit.aet.hephaestus.integration.scm.domain.common.PostgresStringUtils.sanitize;

import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The scalar change a webhook or sync observed. The caller owns the transaction and the relationships. */
@NamedInterface("spi")
public record PullRequestChange(
        Identity identity,
        @Nullable String title,
        @Nullable String body,
        Issue.State state,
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
        Readiness readiness) {

    /** A stable number can survive issue promotion. A reusable number must still belong to this native ID. */
    public enum Numbering {
        STABLE,
        REUSABLE
    }

    public record Identity(long providerId, long nativeId, long repositoryId, int number, Numbering numbering) {}

    public record Merge(
            boolean merged,
            @Nullable Instant at,
            @Nullable Long mergedById,
            @Nullable String commitSha) {}

    public record Revision(
            @Nullable String headRefName,
            @Nullable String baseRefName,
            @Nullable String headRefOid,
            @Nullable String baseRefOid) {}

    /** An omitted count preserves the stored value. A reported zero replaces it. */
    public record Counts(
            @Nullable Integer comments,
            @Nullable Integer commits,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles) {
        public static final Counts OMITTED = new Counts(null, null, null, null, null);
    }

    public record Readiness(
            @Nullable ReviewDecision decision,
            @Nullable MergeStateStatus status,
            @Nullable Boolean mergeable) {
        public static final Readiness OMITTED = new Readiness(null, null, null);
    }

    /** The row at the number, even when a newer version or another item prevented the write. */
    public record Result(PullRequest stored, boolean written) {}

    /**
     * The native upsert clears the persistence context. Reload under the same lock, including on refusal:
     * a concurrent insert can have claimed a number the caller found empty.
     */
    public Result upsert(PullRequestRepository pullRequests, Instant lastSyncAt) {
        int written = pullRequests.upsertCore(
                identity.nativeId(),
                identity.providerId(),
                identity.number(),
                Objects.requireNonNullElse(sanitize(title), ""),
                sanitize(body),
                state.name(),
                null, // Only issues have a state reason.
                htmlUrl,
                locked,
                closedAt,
                counts.comments(),
                lastSyncAt,
                createdAt,
                updatedAt,
                authorId,
                identity.repositoryId(),
                milestoneId,
                merge.at(),
                draft,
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
                identity.numbering() == Numbering.REUSABLE);
        PullRequest stored = pullRequests
                .findByRepositoryIdAndNumber(identity.repositoryId(), identity.number())
                .orElseThrow(() -> new IllegalStateException("PullRequest not found after upsert: repositoryId="
                        + identity.repositoryId()
                        + ", number="
                        + identity.number()));
        return new Result(stored, written != 0);
    }
}
