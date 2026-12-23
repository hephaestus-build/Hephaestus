package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkLookup {
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final ErasedGitLabReviews erased;
    private final List<ScmDiscussionSource> discussions;
    private final MeterRegistry meters;

    /** A failed provider read leaves capture to report the gap from the mirror. */
    void readDiscussion(long workspaceId, IntegrationKind kind, ScmDiscussionSource.Target target) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A discussion is fetched only outside a database transaction");
        Outcome outcome;
        String error = "";
        try {
            outcome = discussions.stream()
                    .filter(source -> source.kind() == kind)
                    .findFirst()
                    .map(source -> source.read(workspaceId, target))
                    .orElse(Outcome.NOT_ADMITTED);
        } catch (RuntimeException failure) {
            error = ", error=" + failure.getClass().getSimpleName();
            outcome = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class) != null
                    ? Outcome.RATE_LIMITED
                    : Outcome.PROVIDER_ERROR;
        }
        Counter.builder(ScmMetrics.DISCUSSION_READS)
                .description("Provider discussion reads before evidence capture")
                .tag("provider", kind.name().toLowerCase(Locale.ROOT))
                .tag("outcome", outcome.name().toLowerCase(Locale.ROOT))
                .register(meters)
                .increment();
        (outcome == Outcome.WHOLE ? log.atInfo() : log.atWarn())
                .log(
                        "Discussion read before capture: provider={}, outcome={}, workspaceId={}, issueId={}{}",
                        kind,
                        outcome,
                        workspaceId,
                        target.id(),
                        error);
    }

    Optional<Issue> find(ItemKind kind, long sourceId) {
        if (kind.equals(ScmItemEvents.PULL_REQUEST))
            return pullRequests.findByIdWithAuthorAndRepository(sourceId).map(Issue.class::cast);
        if (kind.equals(ScmItemEvents.ISSUE)) return issues.findByIdWithAuthorAndRepository(sourceId);
        return Optional.empty();
    }

    /**
     * The stored provider review with {@code sourceId}; refuses as {@link ScmItemService#gone} without one. A GitLab
     * review without an author refuses the same way: its reviewer was erased, so it is nobody's work any more (#6209).
     */
    PullRequestReview review(long sourceId) {
        var review = reviews.findById(sourceId).orElseThrow(ScmItemService::gone);
        if (review.getAuthor() == null && !erased.among(List.of(sourceId)).isEmpty()) throw ScmItemService.gone();
        return review;
    }

    /** The stored reviews among {@code reviewIds}, by id, each with its pull request's author. */
    Map<Long, PullRequestReview> withPullRequestAuthor(Set<Long> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        return reviews.findAllByIdWithPullRequestAuthor(reviewIds).stream()
                .collect(Collectors.toMap(review -> Objects.requireNonNull(review.getId()), Function.identity()));
    }

    /** Which of {@code reviewIds} are GitLab reviews whose reviewer was erased: nobody's work, so no listing holds them. */
    Set<Long> unattributable(List<Long> reviewIds) {
        return erased.among(reviewIds);
    }

    record Work(Issue work, @Nullable PullRequestReview review) {}

    /** The work as stored now: a review's pull request, or the issue or pull request itself. */
    Work current(ItemRef item) {
        long sourceId = Objects.requireNonNull(item.sourceId());
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) {
            var review = review(sourceId);
            return new Work(Objects.requireNonNull(review.getPullRequest()), review);
        }
        return new Work(find(item.kind(), sourceId).orElseThrow(ScmItemService::gone), null);
    }
}
