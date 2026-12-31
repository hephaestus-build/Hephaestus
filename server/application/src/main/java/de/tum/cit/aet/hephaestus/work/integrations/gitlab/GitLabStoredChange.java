package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Note;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.GitLabLabel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Position;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.ReviewState;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Side;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.StoredLineComment;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.StoredReview;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.ThreadState;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion.Words;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues.Named;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues.NamedIssue;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues.State;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** GitLab's own rows of a merge request, as the readers of changes take them. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabStoredChange {
    private static final Comparator<StoredReview> OLDEST_FIRST = Comparator.comparing(
                    (StoredReview review) -> review.words().at(), Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(review -> review.words().nativeId())
            .thenComparing(StoredReview::state);

    private final GitLabIssueRepository issues;
    private final ApprovalRepository approvals;
    private final ReviewerRepository reviewers;
    private final NoteRepository notes;

    ChangeDiscussion.Stored discussion(MergeRequest mergeRequest) {
        return new Discussion(mergeRequest);
    }

    LinkedIssues.Stored work(MergeRequest mergeRequest) {
        return new Work(mergeRequest);
    }

    private static StoredReview approval(Approval approval) {
        return new StoredReview(
                approval.getId(),
                decision(approval.getUser(), approval.getApprovedAt()),
                null,
                ReviewState.APPROVED,
                approval.getWithdrawnAt() != null);
    }

    /** A request for changes has no item of its own: GitLab keeps it only on the reviewer. */
    private static StoredReview requestedChanges(Reviewer reviewer) {
        return new StoredReview(
                null,
                decision(reviewer.getUser(), reviewer.getStateChangedAt()),
                null,
                ReviewState.CHANGES_REQUESTED,
                false);
    }

    /** GitLab gives a decision no id. The person tells it from the others of the merge request. */
    private static Words decision(User person, @Nullable Instant at) {
        return new Words(person.getNativeId(), person, at, null, null, false);
    }

    private static Words words(Note note) {
        return new Words(
                note.getNativeId(),
                note.getAuthor(),
                note.getCreatedAt(),
                note.getUpdatedAt(),
                note.getBody(),
                note.isAuthoredTextErased());
    }

    /** @param started the note that started the discussion */
    private static StoredLineComment lineComment(Note note, Note started) {
        var discussion = note.getDiscussion();
        return new StoredLineComment(
                words(note),
                discussion == null ? null : discussion.getNativeId(),
                discussion == null
                        ? null
                        : Boolean.TRUE.equals(discussion.getResolved()) ? ThreadState.RESOLVED : ThreadState.UNRESOLVED,
                note.getLine() == null,
                position(note),
                started.equals(note) ? null : started.getNativeId());
    }

    static @Nullable Position position(Note note) {
        var path = note.getPath();
        var line = note.getLine();
        if (path == null || line == null) return null;
        var side = note.getNewLine() != null ? Side.RIGHT : Side.LEFT;
        // The two sides count their lines apart, so a range from one to the other has no first line on this side.
        Integer start = null;
        if (note.getLineRange() != null
                && note.getLineRange().get("start") instanceof Map<?, ?> first
                && first.get(side == Side.RIGHT ? "new_line" : "old_line") instanceof Number number
                && number.intValue() != line) start = number.intValue();
        return Position.of(path, note.getCommitSha(), start, line, side, side);
    }

    private static NamedIssue issue(GitLabIssue issue) {
        return new NamedIssue(
                issue.getId(),
                issue.getIid(),
                issue.getAuthor(),
                issue.isAuthoredTextErased(),
                // An issue that waits for its first read has no item, so a reader gets only its number.
                Objects.requireNonNullElse(issue.getTitle(), ""),
                issue.getDescription(),
                issue.getState() == GitLabIssue.State.CLOSED ? State.CLOSED : State.OPEN,
                issue.getCreatedAt(),
                issue.getClosedAt(),
                issue.getWebUrl(),
                issue.getLabels().stream().map(GitLabLabel::getName).sorted().toList());
    }

    @RequiredArgsConstructor
    private final class Discussion implements ChangeDiscussion.Stored {
        private final MergeRequest mergeRequest;

        @Override
        public long changeId() {
            return mergeRequest.getId();
        }

        @Override
        public @Nullable String limitation() {
            var unstored = mergeRequest.getDiscussionsUnstoredNotes();
            return ScmDiscussionSource.limitation(
                    IntegrationKind.GITLAB,
                    mergeRequest.getDiscussionsReadWhole(),
                    unstored == null ? null : Issue.UnstoredNotes.valueOf(unstored.name()));
        }

        @Override
        public List<StoredReview> reviews() {
            return Stream.concat(
                            approvals.findByMergeRequest_Id(mergeRequest.getId()).stream()
                                    .map(GitLabStoredChange::approval),
                            reviewers.findByMergeRequest_Id(mergeRequest.getId()).stream()
                                    .filter(reviewer -> reviewer.getState() == Reviewer.State.REQUESTED_CHANGES)
                                    .map(GitLabStoredChange::requestedChanges))
                    .sorted(OLDEST_FIRST)
                    .toList();
        }

        @Override
        public List<StoredLineComment> lineComments() {
            Map<Long, Note> started = new HashMap<>();
            return notes.findOnChanges(mergeRequest.getId()).stream()
                    .map(note -> {
                        var discussion = note.getDiscussion();
                        return lineComment(
                                note,
                                discussion == null ? note : started.computeIfAbsent(discussion.getId(), _ -> note));
                    })
                    .toList();
        }

        @Override
        public List<Words> comments() {
            return notes.findOnWhole(mergeRequest.getId()).stream()
                    .map(GitLabStoredChange::words)
                    .toList();
        }
    }

    @RequiredArgsConstructor
    private final class Work implements LinkedIssues.Stored {
        private final MergeRequest mergeRequest;

        @Override
        public List<NamedIssue> closing() {
            return mergeRequest.getClosingIssues().stream()
                    .filter(issue -> issue.getDeletedAt() == null
                            && mergeRequest
                                    .getProject()
                                    .getId()
                                    .equals(issue.getProject().getId()))
                    .map(GitLabStoredChange::issue)
                    .toList();
        }

        /** Issues and merge requests have separate numbers in GitLab. */
        @Override
        public List<Named> numbered(Collection<Integer> numbers) {
            return issues
                    .findByProject_IdAndIidInAndDeletedAtIsNull(
                            mergeRequest.getProject().getId(), numbers)
                    .stream()
                    .<Named>map(GitLabStoredChange::issue)
                    .toList();
        }
    }
}
