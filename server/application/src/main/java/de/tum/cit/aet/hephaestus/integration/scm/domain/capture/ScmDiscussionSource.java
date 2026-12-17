package de.tum.cit.aet.hephaestus.integration.scm.domain.capture;

import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import java.util.Set;

/** Reads one page before capture. Only a whole read can close the gap in the mirror. */
public interface ScmDiscussionSource {
    Set<SourceKind> PULL_REQUEST = Set.of(
            PullRequestContentSource.COMMENTS, ReviewThreadContentSource.KIND, GeneralReviewCommentContentSource.KIND);

    IntegrationKind kind();

    void read(long workspaceId, Issue work);
}
