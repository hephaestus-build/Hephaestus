package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabel;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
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

    /** An issue, in the general words of the events. */
    public static ScmEventPayload.IssueData issue(GitLabIssue issue) {
        boolean closed = issue.getState() == GitLabIssue.State.CLOSED;
        GitLabMilestone milestone = issue.getMilestone();
        return new ScmEventPayload.IssueData(
                issue.getId(),
                issue.getIid(),
                Objects.requireNonNullElse(issue.getTitle(), ""),
                issue.getDescription(),
                closed ? StoredWork.State.CLOSED : StoredWork.State.OPEN,
                !closed ? null : issue.isClosedAsDuplicate() ? "DUPLICATE" : "COMPLETED",
                issue.getWebUrl(),
                issue.getProject().ref(),
                id(issue.getAuthor()),
                issue.getType(),
                milestone == null ? null : milestone.getTitle(),
                issue.getLabels().stream().map(GitLabLabel::getName).toList(),
                issue.getAssignees().stream()
                        .map(ProviderUser::getLogin)
                        .filter(Objects::nonNull)
                        .toList(),
                issue.getCreatedAt(),
                issue.getUpdatedAt(),
                issue.getClosedAt());
    }

    /** A merge request, in the general words of the events. GitLab's "locked" is a merge request that is still open. */
    public static ScmEventPayload.PullRequestData pullRequest(MergeRequest mergeRequest) {
        return new ScmEventPayload.PullRequestData(
                mergeRequest.getId(),
                mergeRequest.getIid(),
                Objects.requireNonNullElse(mergeRequest.getTitle(), ""),
                mergeRequest.getDescription(),
                mergeRequest.isMerged()
                        ? StoredWork.State.MERGED
                        : mergeRequest.getState() == MergeRequest.State.CLOSED
                                ? StoredWork.State.CLOSED
                                : StoredWork.State.OPEN,
                mergeRequest.isDraft(),
                mergeRequest.isMerged(),
                Objects.requireNonNullElse(mergeRequest.getAdditions(), 0),
                Objects.requireNonNullElse(mergeRequest.getDeletions(), 0),
                Objects.requireNonNullElse(mergeRequest.getChangedFiles(), 0),
                mergeRequest.getWebUrl(),
                mergeRequest.getProject().ref(),
                id(mergeRequest.getAuthor()),
                mergeRequest.getCreatedAt(),
                mergeRequest.getUpdatedAt(),
                mergeRequest.getClosedAt(),
                mergeRequest.getMergedAt(),
                id(mergeRequest.getMergeUser()),
                mergeRequest.getHeadSha());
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

    private static @Nullable Long id(@Nullable ProviderUser user) {
        return user == null ? null : user.getId();
    }
}
