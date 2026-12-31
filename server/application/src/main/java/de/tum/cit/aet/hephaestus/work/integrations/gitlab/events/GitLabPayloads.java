package de.tum.cit.aet.hephaestus.work.integrations.gitlab.events;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Note;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** What an event says of one of GitLab's rows. It is read while the row is attached, so a listener meets no lazy link. */
public final class GitLabPayloads {
    private GitLabPayloads() {}

    public static ScmEventPayload.CommentData comment(Note note) {
        return new ScmEventPayload.CommentData(
                note.getId(),
                note.getBody(),
                note.getWebUrl(),
                id(note.getAuthor()),
                note.getCreatedAt(),
                note.getUpdatedAt(),
                note.getWork().getId(),
                note.getWork().getProject().getId());
    }

    /** A note on the changes. */
    public static ScmEventPayload.ReviewCommentData lineComment(Note note) {
        Integer line = note.getLine();
        return new ScmEventPayload.ReviewCommentData(
                note.getId(),
                note.getBody(),
                Objects.requireNonNullElse(note.getPath(), ""),
                line == null ? 0 : line,
                note.getWebUrl(),
                null,
                id(note.getAuthor()),
                note.getCreatedAt(),
                note.getUpdatedAt(),
                note.getWork().getId(),
                note.getWork().getProject().getId());
    }

    /**
     * One submission of a review. GitLab stores no review: an approval is one, and so is a discussion that somebody
     * starts on a line of another person's changes.
     *
     * @param id the row id of the approval or of the discussion. Both tables take their ids from one sequence.
     */
    public static ScmEventPayload.ReviewData review(
            long id,
            PullRequestReview.State state,
            MergeRequest mergeRequest,
            User reviewer,
            @Nullable String webUrl,
            @Nullable Instant submittedAt) {
        return new ScmEventPayload.ReviewData(
                id,
                null,
                state,
                false,
                webUrl,
                reviewer.getId(),
                reviewer.getType() == User.Type.USER,
                mergeRequest.getId(),
                submittedAt,
                submittedAt,
                mergeRequest.getProject().getId());
    }

    private static @Nullable Long id(@Nullable User user) {
        return user == null ? null : user.getId();
    }
}
