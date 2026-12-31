package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository.Scope;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.AssignedIssue;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.AskedReviewer;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Change;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.CodeThread;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.ThreadComment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenCommit;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** What {@link SharedToolOwnWork} answers for a stored row. */
final class SharedToolWorkRows {
    private SharedToolWorkRows() {}

    static Change change(PullRequest pull, @Nullable IntegrationKind kind, Scope scope) {
        boolean counted = pull.countsKnown();
        return new Change(
                work(pull, scope),
                pull.getBody(),
                ScmDiscussionSource.limitation(kind, pull.getDiscussionReadWhole(), pull.getDiscussionUnstoredNotes())
                        == null,
                pull.mergeKnown() ? pull.isMerged() : null,
                person(pull.getMergedBy()),
                pull.getLastSyncAt(),
                pull.getMergeable(),
                name(pull.getMergeStateStatus()),
                name(pull.getReviewDecision()),
                pull.getBaseRefName(),
                pull.getHeadRefName(),
                pull.getHeadRefOid(),
                name(pull.getHeadCheckState()),
                pull.getHeadCheckSha(),
                pull.getHeadCheckObservedAt(),
                counted ? pull.getCommits() : null,
                counted ? pull.getChangedFiles() : null);
    }

    static AskedReviewer asked(RequestedReviewer request, boolean missingStateIsUnknown, Set<Long> awaiting) {
        return new AskedReviewer(
                request.getUser().getLogin(),
                (!missingStateIsUnknown && request.getReviewState() == null)
                        || awaiting.contains(request.getUser().getId()),
                name(request.getReviewState()));
    }

    static List<Work> works(List<? extends Issue> found, Scope scope) {
        return found.stream().map(issue -> work(issue, scope)).toList();
    }

    static Work work(Issue item, Scope scope) {
        Repository repository = item.getRepository();
        Long repositoryId = repository == null ? null : repository.getId();
        PullRequest pull = item instanceof PullRequest change ? change : null;
        return new Work(
                item.getId(),
                pull != null,
                item.getNumber(),
                item.getTitle(),
                item.getHtmlUrl(),
                repositoryId,
                repository == null ? null : repository.getNameWithOwner(),
                name(item.getState()),
                pull != null && pull.isDraft(),
                pull != null && pull.isMerged(),
                person(item.getAuthor()),
                item.getCreatedAt(),
                item.getUpdatedAt(),
                item.getClosedAt(),
                pull == null ? null : pull.getMergedAt(),
                pull != null && scope.readsCodeChanges(repositoryId));
    }

    static List<WrittenCommit> commits(List<Commit> found) {
        return found.stream()
                .map(commit -> new WrittenCommit(
                        commit.getRepository().getNameWithOwner(),
                        commit.getSha(),
                        commit.getMessage(),
                        commit.getHtmlUrl(),
                        commit.getAuthoredAt()))
                .toList();
    }

    static Comment comment(IssueComment comment) {
        return new Comment(
                comment.getNativeId(),
                person(comment.getAuthor()),
                comment.getBody(),
                comment.getCreatedAt(),
                comment.getHtmlUrl());
    }

    static ThreadComment threadComment(PullRequestReviewComment comment) {
        PullRequestReviewThread thread = Objects.requireNonNull(comment.getThread());
        User resolver = thread.getResolvedBy();
        return new ThreadComment(
                new CodeThread(
                        thread.getId(),
                        thread.getState().name(),
                        resolver == null ? null : resolver.getLogin(),
                        thread.getPath(),
                        thread.getLine(),
                        thread.getOutdated()),
                new Comment(
                        comment.getNativeId(),
                        person(comment.getAuthor()),
                        comment.getBody(),
                        comment.getCreatedAt(),
                        comment.getHtmlUrl()),
                comment.getDiffHunk());
    }

    static @Nullable Person person(@Nullable User user) {
        return user == null ? null : known(user);
    }

    static Person known(User user) {
        return new Person(user.getId(), user.getLogin(), user.getType() == User.Type.BOT);
    }

    static List<String> labels(Issue item) {
        return item.getLabels().stream().map(Label::getName).sorted().toList();
    }

    private static @Nullable String name(@Nullable Enum<?> value) {
        return value == null ? null : value.name();
    }

    static AssignedIssue assigned(Issue issue) {
        Repository repository = issue.getRepository();
        Milestone milestone = issue.getMilestone();
        return new AssignedIssue(
                issue.getId(),
                issue.getNumber(),
                issue.getTitle(),
                issue.getHtmlUrl(),
                repository == null ? null : repository.getNameWithOwner(),
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getDueOn(),
                issue.getCreatedAt(),
                issue.getUpdatedAt(),
                labels(issue));
    }
}
