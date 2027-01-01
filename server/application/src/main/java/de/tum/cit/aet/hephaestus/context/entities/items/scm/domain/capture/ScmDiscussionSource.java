package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import java.util.Set;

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
    }

    enum Outcome {
        WHOLE,
        PARTIAL_MORE_PAGES,
        COUNT_MISMATCH,
        RATE_LIMITED,
        PROVIDER_ERROR,
        NOTE_NOT_STORED,
        INTERNAL_NOTE,
        NOT_ADMITTED
    }

    ScmDiscussionRead read(long workspaceId, long connectionId, Target target);
}
