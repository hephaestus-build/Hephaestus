package de.tum.cit.aet.hephaestus.work.scm;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueProgress;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredWork;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The stored work of the tools that share their tables. */
@Component
@RequiredArgsConstructor
public class SharedToolStoredWork implements ToolStoredWork, ToolStoredRepositories {
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final ErasedGitLabReviews erased;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;
    private final SharedStoredSourceRepository sources;

    @Override
    public Optional<StoredRevision> revision(long id) {
        return issues.findRevision(id);
    }

    @Override
    public Optional<StoredIssue> issue(long id) {
        return issues.findByIdWithAuthorAndRepository(id)
                .filter(issue -> issue.getRepository() != null)
                .map(this::stored);
    }

    @Override
    public Optional<StoredChange> change(long id) {
        return pullRequests
                .findByIdWithAuthorAndRepository(id)
                .filter(pull -> pull.getRepository() != null)
                .map(SharedToolStoredWork::stored);
    }

    @Override
    public List<StoredIssue> closedBy(long changeId) {
        return pullRequests.findAllClosingIssuesById(changeId).stream()
                .filter(issue -> issue.getRepository() != null)
                .sorted(Comparator.comparing(
                                (Issue issue) -> issue.requireRepository().getId())
                        .thenComparingInt(Issue::getNumber))
                .map(this::stored)
                .toList();
    }

    @Override
    public List<StoredIssue> issues(long repositoryId, Collection<Integer> numbers) {
        return issues.findAllByRepositoryIdAndNumberIn(repositoryId, numbers, false).stream()
                .map(this::stored)
                .toList();
    }

    @Override
    public Map<Integer, Long> changesNumbered(long repositoryId, Collection<Integer> numbers) {
        var together = repositories
                .findById(repositoryId)
                .flatMap(repository -> providers.findById(repository.getProviderId()))
                .filter(provider -> provider.type().numbersIssuesAndChangesTogether());
        if (together.isEmpty()) return Map.of();
        return issues.findAllByRepositoryIdAndNumberIn(repositoryId, numbers, true).stream()
                .filter(PullRequest.class::isInstance)
                .filter(pull -> pull.getDeletedAt() == null)
                .collect(Collectors.toMap(Issue::getNumber, Issue::getId));
    }

    @Override
    public List<StoredReview> reviews(Collection<Long> ids) {
        var found = reviews.findAllByIdWithPullRequestAuthor(ids);
        return erased.without(found).stream().map(this::stored).toList();
    }

    @Override
    public List<StoredRepository> repositories(Collection<Long> ids) {
        return repositories.findAllById(ids).stream()
                .map(SharedToolStoredWork::stored)
                .toList();
    }

    @Override
    public Optional<Long> repositoryId(long providerId, long nativeId) {
        return repositories.findByNativeIdAndProviderId(nativeId, providerId).map(Repository::getId);
    }

    @Override
    public boolean claimForIndex(long repositoryId) {
        return repositories.acquireIndexClaim(repositoryId).isPresent();
    }

    @Override
    public List<Reader> claimReaders(StoredRepository repository, @Nullable Long workspaceId) {
        return List.of();
    }

    @Override
    public boolean monitors(long workspaceId, long connectionId, long repositoryId, boolean available) {
        return available
                ? repositories.isMonitoredOnConnection(workspaceId, connectionId, repositoryId)
                : repositories.monitors(workspaceId, connectionId, repositoryId);
    }

    @Override
    public List<Monitored> monitored(long workspaceId) {
        var rows = sources.findMonitored(workspaceId);
        var byId = repositories(rows.stream()
                        .map(SharedStoredSourceRepository.MonitoredRow::getRepositoryId)
                        .distinct()
                        .toList())
                .stream()
                .collect(Collectors.toMap(StoredRepository::id, Function.identity()));
        return rows.stream()
                .map(row -> new Monitored(
                        row.getMonitorId(),
                        row.getConnectionId(),
                        row.getPath(),
                        Objects.requireNonNull(byId.get(row.getRepositoryId()))))
                .toList();
    }

    StoredReview stored(PullRequestReview review) {
        var pull = Objects.requireNonNull(review.getPullRequest());
        var state = StoredReview.State.valueOf(review.getState().name());
        // GitLab withdraws an approval in place, so the row does not say any more what the decision was.
        boolean withdrawn = state == StoredReview.State.DISMISSED
                && providers
                        .findById(Objects.requireNonNull(review.getProviderId()))
                        .filter(provider -> provider.type() == IdentityProviderType.GITLAB)
                        .isPresent();
        return new StoredReview(
                Objects.requireNonNull(review.getId()),
                Objects.requireNonNull(review.getNativeId()),
                Objects.requireNonNull(pull.getId()),
                pull.getAuthor(),
                review.getAuthor(),
                state,
                withdrawn ? StoredReview.State.APPROVED : state,
                review.isDismissed() || withdrawn,
                review.getBody(),
                review.getCommitId(),
                review.getHtmlUrl(),
                review.isAuthoredTextErased(),
                review.getSubmittedAt(),
                review.getUpdatedAt());
    }

    private StoredIssue stored(Issue issue) {
        var children = issue.getSubIssuesTotal() == null || issue.getSubIssuesCompleted() == null
                ? issues.countChildrenByParentIssueId(issue.getId(), Issue.State.CLOSED)
                : null;
        var progress = IssueProgress.of(issue, children);
        var total = progress.total();
        var completed = progress.completed();
        var source = progress.source();
        return new StoredIssue(
                work(issue),
                issue.getStateReason() == null ? null : issue.getStateReason().name(),
                issue.getIssueType() == null ? null : issue.getIssueType().getName(),
                issue.isLocked(),
                total == null || completed == null || source == null
                        ? null
                        : new StoredIssue.Children(total, completed, source),
                issue.getParentIssue() == null ? null : issue.getParentIssue().getId());
    }

    private static StoredChange stored(PullRequest pull) {
        var runs = pull.getHeadCheckRuns();
        return new StoredChange(
                work(pull),
                pull.getBaseRefOid(),
                pull.getHeadRefOid(),
                pull.getBaseRefName(),
                pull.getHeadRefName(),
                pull.isDraft(),
                pull.isMerged(),
                pull.getMergedAt(),
                pull.getMergedBy(),
                pull.countsKnown()
                        ? new StoredChange.Counts(pull.getAdditions(), pull.getDeletions(), pull.getChangedFiles())
                        : null,
                pull.getReviewDecision() == null
                        ? null
                        : pull.getReviewDecision().name(),
                null,
                Stream.of(pull.getHeadRefOid(), pull.getHeadCheckSha(), runs == null ? null : runs.sha())
                        .filter(Objects::nonNull)
                        .distinct()
                        .map(commit -> PullRequestChecksRecord.current(pull, commit))
                        .toList());
    }

    private static StoredWork work(Issue work) {
        return new StoredWork(
                work.getId(),
                work.getNativeId(),
                stored(work.requireRepository()),
                work.getNumber(),
                work.getHtmlUrl(),
                work.getTitle(),
                work.getBody(),
                work.getState() == null
                        ? null
                        : StoredWork.State.valueOf(work.getState().name()),
                work.getAuthor(),
                List.copyOf(work.getAssignees()),
                work.getLabels().stream().map(Label::getName).toList(),
                work.getMilestone() == null ? null : work.getMilestone().getTitle(),
                work.isAuthoredTextErased(),
                work.getCreatedAt(),
                work.getUpdatedAt(),
                work.getClosedAt(),
                work.getDeletedAt(),
                work.getLastSyncAt());
    }

    private static StoredRepository stored(Repository repository) {
        return new StoredRepository(
                repository.getId(),
                repository.getProviderId(),
                repository.getNativeId(),
                repository.getNameWithOwner(),
                repository.getHtmlUrl(),
                repository.getUpdatedAt() != null ? repository.getUpdatedAt() : repository.getCreatedAt());
    }
}
