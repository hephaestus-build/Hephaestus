package de.tum.cit.aet.hephaestus.work.scm;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.mockito.quality.Strictness;

/** The stored work of the shared tables, over the repositories that a test doubles. */
public final class SharedStoredWorkFixtures {
    /** The provider that {@link #over} knows as GitLab when the test gives no lookup. */
    public static final long GITLAB_PROVIDER = 900L;

    private static final AtomicLong IDS = new AtomicLong(1_000_000);

    private SharedStoredWorkFixtures() {}

    /** Reads through these doubles. A repository that is not given holds nothing. Without a lookup, every provider but {@link #GITLAB_PROVIDER} is GitHub. */
    public static StoredWorkReader over(Object... doubles) {
        var given = List.of(doubles);
        var issues = pick(IssueRepository.class, given);
        var pullRequests = pick(PullRequestRepository.class, given);
        var reviews = pick(PullRequestReviewRepository.class, given);
        var providers = given.stream()
                .filter(IdentityProviderLookup.class::isInstance)
                .map(IdentityProviderLookup.class::cast)
                .findFirst()
                .orElseGet(() -> defaultProviders());
        var erased = new ErasedGitLabReviews(reviews, providers);
        var work = new SharedToolStoredWork(
                issues,
                pullRequests,
                reviews,
                erased,
                pick(RepositoryRepository.class, given),
                providers,
                pick(SharedStoredSourceRepository.class, given));
        var discussions = new SharedToolStoredDiscussions(
                issues,
                pullRequests,
                pick(IssueCommentRepository.class, given),
                pick(PullRequestReviewCommentRepository.class, given),
                pick(PullRequestReviewThreadRepository.class, given),
                reviews,
                erased,
                pick(SharedDiscussionEntryRepository.class, given),
                providers,
                work);
        var sources = new SharedToolStoredSources(pick(SharedStoredSourceRepository.class, given));
        return new StoredWorkReader(List.of(work), List.of(discussions), List.of(work), List.of(sources));
    }

    private static IdentityProviderLookup defaultProviders() {
        var providers = mock(IdentityProviderLookup.class, withSettings().strictness(Strictness.LENIENT));
        lenient().when(providers.findById(anyLong())).thenAnswer(call -> {
            long id = call.getArgument(0);
            var type = id == GITLAB_PROVIDER ? IdentityProviderType.GITLAB : IdentityProviderType.GITHUB;
            return Optional.of(new IdentityProviderLookup.Provider(id, type, "https://scm.example"));
        });
        return providers;
    }

    public static StoredChange stored(PullRequest pull) {
        var pullRequests = mock(PullRequestRepository.class, withSettings().strictness(Strictness.LENIENT));
        holds(pullRequests, complete(pull).getId(), pull);
        return over(pullRequests).change(pull.getId()).orElseThrow();
    }

    public static StoredIssue stored(Issue issue) {
        var issues = mock(IssueRepository.class, withSettings().strictness(Strictness.LENIENT));
        holds(issues, complete(issue).getId(), issue);
        return over(issues).issue(issue.getId()).orElseThrow();
    }

    /** The review needs its change; the other columns are filled as {@link #complete} does. */
    public static StoredReview stored(PullRequestReview review) {
        if (review.getId() == null) review.setId(IDS.incrementAndGet());
        if (review.getNativeId() == null) review.setNativeId(review.getId());
        if (review.getProviderId() == null) review.setProviderId(1L);
        if (review.getState() == null) review.setState(PullRequestReview.State.COMMENTED);
        var reviews = mock(PullRequestReviewRepository.class, withSettings().strictness(Strictness.LENIENT));
        lenient()
                .when(reviews.findAllByIdWithPullRequestAuthor(List.of(review.getId())))
                .thenReturn(List.of(review));
        return over(reviews).review(review.getId()).orElseThrow();
    }

    /** The row, or no row for null, by each read of one issue. */
    public static void holds(IssueRepository issues, long id, @Nullable Issue issue) {
        var row = Optional.ofNullable(issue);
        row.ifPresent(SharedStoredWorkFixtures::complete);
        lenient().when(issues.findByIdWithRepository(id)).thenReturn(row);
        lenient().when(issues.findByIdWithAuthorAndRepository(id)).thenReturn(row);
    }

    /** The row, or no row for null, by each read of one change. */
    public static void holds(PullRequestRepository pullRequests, long id, @Nullable PullRequest pull) {
        var row = Optional.ofNullable(pull);
        row.ifPresent(SharedStoredWorkFixtures::complete);
        lenient().when(pullRequests.findById(id)).thenReturn(row);
        lenient().when(pullRequests.findByIdWithAuthorAndRepository(id)).thenReturn(row);
    }

    /** Gives a row the columns that no stored row is without, where the test has no opinion on them. */
    public static <T extends Issue> T complete(T work) {
        if (work.getId() == null) work.setId(IDS.incrementAndGet());
        if (work.getNativeId() == null) work.setNativeId(work.getId());
        if (work.getProviderId() == null) work.setProviderId(1L);
        if (work.getRepository() == null) work.setRepository(new Repository());
        var repository = work.requireRepository();
        if (repository.getId() == null) repository.setId(IDS.incrementAndGet());
        if (repository.getNativeId() == null) repository.setNativeId(repository.getId());
        if (repository.getProviderId() == null) repository.setProviderId(work.getProviderId());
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
