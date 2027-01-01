package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredDiscussion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment.Side;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredThread;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredDiscussions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.ReviewerRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** What people wrote on GitLab's issues and merge requests, as evidence reads it. */
@Component
@RequiredArgsConstructor
class GitLabStoredDiscussions implements ToolStoredDiscussions {
    private static final Comparator<@Nullable Instant> NEWEST = Comparator.nullsFirst(Comparator.reverseOrder());

    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;
    private final NoteRepository notes;
    private final ApprovalRepository approvals;
    private final ReviewerRepository reviewers;
    private final GitLabDiscussionEntryRepository entries;

    @Override
    public Optional<StoredDiscussion> state(long workId) {
        var change = mergeRequests.findById(workId);
        if (change.isPresent()) return change.map(GitLabStoredDiscussions::state);
        return issues.findById(workId).map(this::state);
    }

    private static StoredDiscussion state(MergeRequest change) {
        var unstored = change.getDiscussionsUnstoredNotes();
        var whole = change.getDiscussionsReadWhole();
        return new StoredDiscussion(limitation(whole, unstored), unstored == null || !Boolean.TRUE.equals(whole));
    }

    private StoredDiscussion state(GitLabIssue issue) {
        // A larger count of GitLab proves that notes are missing. A smaller one does not prove that the copy is
        // current.
        Integer expected = issue.getUserNotesCount();
        String gap = null;
        if (expected == null) gap = ScmCapturedWork.COMMENT_COUNT_UNKNOWN;
        else if (expected > notes.countByIssue_Id(issue.getId())) gap = ScmCapturedWork.COMMENTS_NOT_READ_WHOLE;
        var unstored = issue.getDiscussionsUnstoredNotes();
        var reason = limitation(gap == null, unstored);
        var limitation = gap != null && ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE.equals(reason) ? gap : reason;
        // GitLab counts even the notes that we could not store. Sync owns the next read of a known gap.
        boolean known = expected != null && unstored != null && unstored != UnstoredNotes.NONE;
        return new StoredDiscussion(limitation, unstored == null || (gap != null && !known));
    }

    private static @Nullable String limitation(@Nullable Boolean whole, @Nullable UnstoredNotes unstored) {
        return switch (unstored) {
            case INTERNAL -> Outcome.INTERNAL_NOTE.name();
            case REFUSED -> Outcome.NOTE_NOT_STORED.name();
            case NONE -> Boolean.TRUE.equals(whole) ? null : ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE;
            case null -> ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE;
        };
    }

    @Override
    public List<StoredMessage> messages(long workId) {
        return notes.findOnWork(workId).stream()
                .sorted(newest())
                .map(note -> new StoredMessage(
                        note.getNativeId(),
                        note.getAuthor(),
                        note.getBody(),
                        note.isAuthoredTextErased(),
                        note.getCreatedAt(),
                        note.getUpdatedAt()))
                .toList();
    }

    @Override
    public List<StoredLineComment> lineComments(long changeId, int limit) {
        var stored = notes.findOnChanges(changeId);
        var starts = starts(stored);
        return stored.stream()
                .sorted(newest())
                .limit(limit)
                .map(note -> comment(note, starts))
                .toList();
    }

    private static StoredLineComment comment(Note note, Map<Long, Note> starts) {
        var discussion = note.getDiscussion();
        var start = discussion == null ? null : starts.get(discussion.getId());
        Integer line = note.getLine();
        var side = note.getNewLine() != null ? Side.RIGHT : note.getOldLine() != null ? Side.LEFT : null;
        String commit = note.getCommitSha();
        return new StoredLineComment(
                note.getId(),
                note.getNativeId(),
                discussion == null
                        ? null
                        : new StoredLineComment.InThread(
                                discussion.getId(),
                                discussion.getNativeId(),
                                Boolean.TRUE.equals(discussion.getResolved()),
                                discussion.getResolvedAt()),
                start == null || start.equals(note)
                        ? null
                        : new StoredLineComment.Parent(
                                start.getId(), start.getNativeId(), start.getAuthor(), start.getBody()),
                Objects.requireNonNull(note.getPath()),
                line,
                side,
                null,
                commit,
                commit == null || line == null ? null : new StoredLineComment.Position(null, line, null, side),
                note.getAuthor(),
                note.getBody(),
                note.isAuthoredTextErased(),
                note.getCreatedAt(),
                note.getUpdatedAt());
    }

    @Override
    public List<StoredThread> threads(long changeId) {
        var byDiscussion = notes.findOnChanges(changeId).stream()
                .filter(note -> note.getDiscussion() != null)
                .sorted(newest().reversed())
                .collect(Collectors.groupingBy(
                        note -> Objects.requireNonNull(note.getDiscussion()).getId(),
                        TreeMap::new,
                        Collectors.toList()));
        return byDiscussion.values().stream()
                .map(GitLabStoredDiscussions::thread)
                .toList();
    }

    private static StoredThread thread(List<Note> stored) {
        var start = stored.getFirst();
        var discussion = Objects.requireNonNull(start.getDiscussion());
        var resolver = discussion.getResolvedBy();
        return new StoredThread(
                discussion.getId(),
                start.getPath(),
                start.getLine(),
                Boolean.TRUE.equals(discussion.getResolved()),
                resolver == null ? null : resolver.getLogin(),
                discussion.getResolvedAt(),
                // GitLab drops the lines of a note when a push takes them out of the changes.
                start.getLine() == null,
                discussion.getCreatedAt(),
                stored.stream()
                        .map(note -> new StoredThread.Comment(note.getNativeId(), note.getBody()))
                        .toList());
    }

    @Override
    public List<StoredReview> reviewsOf(long changeId) {
        return Stream.concat(
                        approvals.findByMergeRequest_Id(changeId).stream().map(GitLabStoredWork::approval),
                        reviewers.findByMergeRequest_Id(changeId).stream()
                                .filter(reviewer -> reviewer.getState() == Reviewer.State.REQUESTED_CHANGES)
                                .map(GitLabStoredWork::requestedChanges))
                .sorted(Comparator.comparing(StoredReview::submittedAt, NEWEST)
                        .thenComparing(StoredReview::nativeId, Comparator.reverseOrder()))
                .toList();
    }

    @Override
    public Set<Entry> present(long workspaceId, long workId, Set<Entry> requested) {
        return entries
                .findPresent(workspaceId, workId, new GitLabDiscussionEntryRepository.Requested(requested))
                .stream()
                .map(row -> new Entry(Kind.valueOf(row.kind()), row.id()))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Map<Long, Note> starts(List<Note> stored) {
        return stored.stream()
                .filter(note -> note.getDiscussion() != null)
                .collect(Collectors.toMap(
                        note -> Objects.requireNonNull(note.getDiscussion()).getId(),
                        Function.identity(),
                        (one, other) -> newest().compare(one, other) > 0 ? one : other));
    }

    private static Comparator<Note> newest() {
        return Comparator.comparing(Note::getCreatedAt, NEWEST)
                .thenComparing(Note::getNativeId, Comparator.reverseOrder());
    }
}
