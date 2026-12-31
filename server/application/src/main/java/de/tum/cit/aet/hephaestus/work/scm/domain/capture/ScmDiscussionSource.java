package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Reads the discussion before capture. Only a whole read can close the gap in the mirror. */
public interface ScmDiscussionSource {
    Set<SourceKind> PULL_REQUEST = Set.of(
            PullRequestContentSource.COMMENTS, ReviewThreadContentSource.KIND, GeneralReviewCommentContentSource.KIND);

    IntegrationKind kind();

    /** Only the authorized work's identity crosses the transaction boundary. */
    record Target(long id, int number, boolean pullRequest, String repositoryPath, long repositoryId) {
        public static Target of(StoredWork work, boolean change) {
            var repository = work.repository();
            return new Target(work.id(), work.number(), change, repository.path(), repository.id());
        }

        public static Target of(Issue work) {
            var repository = work.requireRepository();
            return new Target(
                    work.getId(),
                    work.getNumber(),
                    work instanceof PullRequest,
                    repository.getNameWithOwner(),
                    repository.getId());
        }
    }

    enum Outcome {
        WHOLE,
        PARTIAL_MORE_PAGES,
        COUNT_MISMATCH,
        RATE_LIMITED,
        PROVIDER_ERROR,
        NOTE_NOT_STORED,
        INTERNAL_NOTE,
        NOT_ADMITTED;

        public static Outcome forNotes(UnstoredNotes notes) {
            return switch (notes) {
                case NONE -> WHOLE;
                case INTERNAL -> INTERNAL_NOTE;
                case REFUSED -> NOTE_NOT_STORED;
            };
        }
    }

    /** Only GitLab reports unstored notes separately from read progress. Older rows have no observation. */
    static @Nullable String limitation(
            @Nullable IntegrationKind kind, @Nullable Boolean readWhole, @Nullable UnstoredNotes notes) {
        if (notes != null && notes != UnstoredNotes.NONE)
            return Outcome.forNotes(notes).name();
        if (!Boolean.TRUE.equals(readWhole) || (!IntegrationKind.GITHUB.equals(kind) && notes == null))
            return ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE;
        return null;
    }

    ScmDiscussionRead read(long workspaceId, long connectionId, Target target);
}
