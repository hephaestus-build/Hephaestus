package de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.PostgresStringUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes what a webhook or a read says a merge request is. GitLab can give the number of a deleted merge request to
 * another one, so a write changes only the row of its own merge request.
 */
@Component
@RequiredArgsConstructor
public class MergeRequestWriter {
    private final MergeRequestRepository mergeRequests;

    @PersistenceContext
    private EntityManager entityManager;

    /** The counts that a write carries. A webhook carries none. */
    public record Counts(
            @Nullable Integer userNotes,
            @Nullable Integer commits,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles) {
        public static final Counts OMITTED = new Counts(null, null, null, null, null);

        boolean ofTheChanges() {
            return commits != null && additions != null && deletions != null && changedFiles != null;
        }
    }

    /** A value that GitLab did not give keeps the stored one, except where a field says otherwise. */
    public record Change(
            Project project,
            long nativeId,
            int iid,
            @Nullable String title,
            @Nullable String description,
            MergeRequest.State state,
            @Nullable String webUrl,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant closedAt,
            @Nullable User author,
            @Nullable GitLabMilestone milestone,
            boolean draft,
            @Nullable Instant mergedAt,
            @Nullable User mergeUser,
            @Nullable String mergeCommitSha,
            @Nullable String sourceBranch,
            @Nullable String targetBranch,
            @Nullable String headSha,
            Counts counts,
            Instant observedAt) {}

    /** @param applied false when the row holds another merge request, or a newer version of this one */
    public record Result(@Nullable MergeRequest stored, boolean applied) {}

    /**
     * @param locked the live row at the number, which the caller locked, or null when the number is free
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result write(@Nullable MergeRequest locked, Change change) {
        MergeRequest row = locked;
        if (row == null) {
            // GitLab does not give a native id to a second merge request. A deleted row of this one comes back.
            row = mergeRequests
                    .findByProviderIdAndNativeId(change.project().getProviderId(), change.nativeId())
                    .orElse(null);
            if (row != null && row.getDeletedAt() == null) return new Result(row, false);
        }
        if (row != null && row.getNativeId() != change.nativeId()) return new Result(row, false);
        if (row != null
                && row.getUpdatedAt() != null
                && (change.updatedAt() == null || change.updatedAt().isBefore(row.getUpdatedAt())))
            return new Result(row, false);
        if (row == null) {
            row = new MergeRequest();
            row.setProviderId(change.project().getProviderId());
            row.setNativeId(change.nativeId());
            row.setCreatedAt(change.createdAt());
        }
        row.setProject(change.project());
        row.setIid(change.iid());
        apply(row, change);
        MergeRequest saved = mergeRequests.saveAndFlush(row);
        // The database empties the words of an erased author. No listener may read the words that were sent.
        entityManager.refresh(saved);
        return new Result(saved, true);
    }

    private static void apply(MergeRequest row, Change change) {
        // The stored base, counts and commit list belong to the stored head and target.
        boolean otherChanges = (change.headSha() != null && !change.headSha().equals(row.getHeadSha()))
                || (change.targetBranch() != null && !change.targetBranch().equals(row.getTargetBranch()));
        boolean countsStand = (row.getReadWholeAt() != null || positive(row.getCommits())) && !otherChanges;
        Counts counts = change.counts();
        row.setTitle(Objects.requireNonNullElse(PostgresStringUtils.sanitize(change.title()), ""));
        row.setDescription(PostgresStringUtils.sanitize(change.description()));
        row.setState(change.state());
        row.setStateObservedAt(change.observedAt());
        if (change.webUrl() != null) row.setWebUrl(change.webUrl());
        // A close at another moment is another act, so its closer is unknown.
        if (!sameSecond(row.getClosedAt(), change.closedAt())) row.setClosedBy(null);
        row.setClosedAt(change.closedAt());
        if (counts.userNotes() != null) row.setUserNotesCount(counts.userNotes());
        row.setLastSyncAt(change.observedAt());
        if (row.getCreatedAt() == null) row.setCreatedAt(change.createdAt());
        row.setUpdatedAt(change.updatedAt());
        if (change.author() != null) row.setAuthor(change.author());
        row.setMilestone(change.milestone());
        row.setMergedAt(change.mergedAt());
        row.setDraft(change.draft());
        row.setCommits(countsStand ? either(counts.commits(), row.getCommits()) : counts.commits());
        row.setAdditions(countsStand ? either(counts.additions(), row.getAdditions()) : counts.additions());
        row.setDeletions(countsStand ? either(counts.deletions(), row.getDeletions()) : counts.deletions());
        row.setChangedFiles(countsStand ? either(counts.changedFiles(), row.getChangedFiles()) : counts.changedFiles());
        if (counts.ofTheChanges()) row.setReadWholeAt(change.observedAt());
        else if (!countsStand) row.setReadWholeAt(null);
        if (change.sourceBranch() != null) row.setSourceBranch(change.sourceBranch());
        if (change.targetBranch() != null) row.setTargetBranch(change.targetBranch());
        if (change.headSha() != null) row.setHeadSha(change.headSha());
        if (otherChanges) {
            row.setBaseSha(null);
            row.setCommitsReadHead(null);
            row.setCommitsUnlistedHead(null);
        }
        if (change.mergeUser() != null) row.setMergeUser(change.mergeUser());
        if (change.mergeCommitSha() != null) row.setMergeCommitSha(change.mergeCommitSha());
        // GitLab names the merge request now, so it is there.
        row.setDeletedAt(null);
    }

    private static boolean positive(@Nullable Integer count) {
        return count != null && count > 0;
    }

    private static @Nullable Integer either(@Nullable Integer given, @Nullable Integer stored) {
        return given != null ? given : stored;
    }

    private static boolean sameSecond(@Nullable Instant stored, @Nullable Instant given) {
        return stored != null
                && given != null
                && stored.truncatedTo(ChronoUnit.SECONDS).equals(given.truncatedTo(ChronoUnit.SECONDS));
    }
}
