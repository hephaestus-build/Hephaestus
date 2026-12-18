package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreviewcomment;

import org.jspecify.annotations.Nullable;

/** A stored diff note that still has an author or words, with the review that it counts for. */
public interface NoteToWithhold {
    long getId();

    long getPullRequestId();

    @Nullable
    Long getReviewId();
}
