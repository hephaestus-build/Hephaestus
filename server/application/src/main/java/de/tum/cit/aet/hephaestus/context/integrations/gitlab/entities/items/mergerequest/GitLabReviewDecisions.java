package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The three system notes in which GitLab says that somebody approved, took an approval back or requested changes.
 * GitLab writes a note of an approval later than the approval and without its time, and its author may have acted again
 * (<a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v19.4.1-ee/app/workers/merge_requests/create_approval_note_worker.rb">provider source</a>).
 * So such a note only asks for a new read of the approvals. A request for changes has no other time than its note.
 */
@Component
@RequiredArgsConstructor
public class GitLabReviewDecisions {
    public static final String APPROVED = "approved this merge request";
    public static final String UNAPPROVED = "unapproved this merge request";
    public static final String REQUESTED_CHANGES = "requested changes";

    private final ReviewerRepository reviewers;

    /** Whether the body of a system note is one of the three. */
    public static boolean isDecision(@Nullable String body) {
        if (body == null) return false;
        return switch (body.strip()) {
            case APPROVED, UNAPPROVED, REQUESTED_CHANGES -> true;
            default -> false;
        };
    }

    /**
     * Records the note on the reviewer's row, if it has something to record there.
     *
     * @param live whether a webhook brings the note. A sync reads each note again, long after the reviewer acted anew.
     * @return whether the reviews of the merge request need a new read
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean record(MergeRequest mergeRequest, ProviderUser author, String body, Instant at, boolean live) {
        if (!REQUESTED_CHANGES.equals(body.strip())) return live && isDecision(body);
        Reviewer reviewer = reviewers
                .findById(new Reviewer.Id(mergeRequest.getId(), author.getId()))
                .orElse(null);
        if (reviewer == null) return live;
        if (reviewer.getStateChangedAt() != null && !at.isAfter(reviewer.getStateChangedAt())) return false;
        Instant observed = mergeRequest.getReviewersObservedAt();
        if (live && (observed == null || at.isAfter(observed))) {
            reviewer.setState(Reviewer.State.REQUESTED_CHANGES);
            mergeRequest.setChangesRequested(true);
        }
        if (reviewer.getState() != Reviewer.State.REQUESTED_CHANGES) return false;
        reviewer.setStateChangedAt(at);
        return live;
    }
}
