package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.mockito.quality.Strictness;

/** The stored work of GitHub, over the repositories that a test doubles, for tests of what reads the work of any tool. */
public final class GitHubStoredWorkFixtures {
    private static final AtomicLong IDS = new AtomicLong(1_000_000);

    private GitHubStoredWorkFixtures() {}

    /** Reads through these doubles. A repository that is not given holds nothing. */
    public static StoredWorkReader over(Object... doubles) {
        var given = List.of(doubles);
        var issues = pick(IssueRepository.class, given);
        var pullRequests = pick(PullRequestRepository.class, given);
        var reviews = pick(PullRequestReviewRepository.class, given);
        var work = new GitHubStoredWork(
                issues,
                pullRequests,
                reviews,
                pick(RepositoryRepository.class, given),
                pick(GitHubStoredSourceRepository.class, given));
        var discussions = new GitHubStoredDiscussions(
                issues,
                pullRequests,
                reviews,
                pick(PullRequestReviewCommentRepository.class, given),
                pick(PullRequestReviewThreadRepository.class, given),
                pick(IssueCommentRepository.class, given));
        return new StoredWorkReader(List.of(work), List.of(discussions), List.of(work), List.of());
    }

    public static StoredChange stored(PullRequest pull) {
        var pullRequests = mock(PullRequestRepository.class, withSettings().strictness(Strictness.LENIENT));
        holds(pullRequests, complete(pull).getId(), pull);
        return over(pullRequests).change(pull.getId()).orElseThrow();
    }

    public static StoredIssue stored(Issue issue) {
        var issues = mock(IssueRepository.class, withSettings().strictness(Strictness.LENIENT));
        holds(issues, complete(issue).getId(), issue);
        lenient().when(issues.countChildrenByParentIssueId(issue.getId(), 1L)).thenReturn(new NoChildren());
        return over(issues).issue(issue.getId()).orElseThrow();
    }

    private record NoChildren() implements IssueRepository.ChildRollup {
        @Override
        public long getTotal() {
            return 0;
        }

        @Override
        public long getCompleted() {
            return 0;
        }
    }

    /** The review needs its change; the other columns are filled as {@link #complete} does. */
    public static StoredReview stored(PullRequestReview review) {
        if (review.getId() == null) review.setId(IDS.incrementAndGet());
        if (review.getNativeId() == null) review.setNativeId(review.getId());
        if (review.getServerId() == null) review.setServerId(1L);
        if (review.getState() == null) review.setState(PullRequestReview.State.COMMENTED);
        var reviews = mock(PullRequestReviewRepository.class, withSettings().strictness(Strictness.LENIENT));
        lenient().when(reviews.findAllByIdWithPeople(List.of(review.getId()))).thenReturn(List.of(review));
        return over(reviews).review(review.getId()).orElseThrow();
    }

    /** The row, or no row for null, by each read of one issue. */
    public static void holds(IssueRepository issues, long id, @Nullable Issue issue) {
        var row = Optional.ofNullable(issue);
        row.ifPresent(GitHubStoredWorkFixtures::complete);
        lenient().when(issues.findById(id)).thenReturn(row);
        lenient().when(issues.findStored(id)).thenReturn(row);
    }

    /** The row, or no row for null, by each read of one change. */
    public static void holds(PullRequestRepository pullRequests, long id, @Nullable PullRequest pull) {
        var row = Optional.ofNullable(pull);
        row.ifPresent(GitHubStoredWorkFixtures::complete);
        lenient().when(pullRequests.findById(id)).thenReturn(row);
        lenient().when(pullRequests.findStored(id)).thenReturn(row);
    }

    /** Gives a row the columns that no stored row is without, where the test has no opinion on them. */
    public static <T extends GitHubWork> T complete(T work) {
        if (work.getId() == null) work.setId(IDS.incrementAndGet());
        if (work.getNativeId() == null) work.setNativeId(work.getId());
        if (work.getServerId() == null) work.setServerId(1L);
        if (work.getRepository() == null) work.setRepository(new Repository());
        var repository = work.getRepository();
        if (repository.getId() == null) repository.setId(IDS.incrementAndGet());
        if (repository.getNativeId() == null) repository.setNativeId(repository.getId());
        if (repository.getServerId() == null) repository.setServerId(work.getServerId());
        if (repository.getNameWithOwner() == null) repository.setNameWithOwner("owner/repo");
        return work;
    }

    /** Gives each comment the ids that no stored comment is without. */
    public static List<PullRequestReviewComment> complete(List<PullRequestReviewComment> comments) {
        for (var comment : comments) {
            if (comment.getId() == null) comment.setId(IDS.incrementAndGet());
            if (comment.getNativeId() == null) comment.setNativeId(comment.getId());
        }
        return comments;
    }

    /** The comments as a read of one issue or change gives them. */
    public static List<StoredMessage> messages(List<IssueComment> comments) {
        return comments.stream()
                .map(comment -> new StoredMessage(
                        comment.getNativeId() == null ? IDS.incrementAndGet() : comment.getNativeId(),
                        comment.getAuthor(),
                        comment.getBody(),
                        comment.isAuthoredTextErased(),
                        comment.getCreatedAt(),
                        comment.getUpdatedAt()))
                .toList();
    }

    private static <T> T pick(Class<T> type, List<Object> given) {
        return given.stream()
                .filter(type::isInstance)
                .map(type::cast)
                .findFirst()
                .orElseGet(() -> mock(type, withSettings().strictness(Strictness.LENIENT)));
    }
}
