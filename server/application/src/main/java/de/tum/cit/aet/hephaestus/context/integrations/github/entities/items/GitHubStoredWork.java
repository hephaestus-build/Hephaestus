package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Collection;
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
import tools.jackson.databind.node.ObjectNode;

/** GitHub's issues, pull requests, reviews and repositories, as the evidence of a review reads them. */
@Component
@RequiredArgsConstructor
class GitHubStoredWork implements ToolStoredWork, ToolStoredRepositories {
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final RepositoryRepository repositories;
    private final GitHubStoredSourceRepository sources;

    @Override
    public Optional<StoredRevision> revision(long id) {
        return issues.findRevision(id).or(() -> pullRequests.findRevision(id));
    }

    @Override
    public Optional<StoredIssue> issue(long id) {
        return issues.findStored(id).map(this::stored);
    }

    @Override
    public Optional<StoredChange> change(long id) {
        return pullRequests
                .findStored(id)
                .map(pull -> stored(pull, pullRequests.findHeadCheckRuns(id).orElse(null)));
    }

    @Override
    public Optional<HeadCheckRuns> checks(long changeId) {
        return pullRequests.findHeadCheckRuns(changeId);
    }

    @Override
    public List<StoredIssue> closedBy(ItemRef change) {
        return pullRequests.findClosingIssuesById(change.workspaceId(), change.connectionId(), change.itemId()).stream()
                .map(this::stored)
                .toList();
    }

    @Override
    public List<StoredIssue> issues(long repositoryId, Collection<Integer> numbers) {
        return issues.findAllByRepositoryIdAndNumberIn(repositoryId, numbers).stream()
                .map(this::stored)
                .toList();
    }

    @Override
    public Map<Integer, Long> changesNumbered(long repositoryId, Collection<Integer> numbers) {
        return pullRequests.findNumbered(repositoryId, numbers).stream()
                .collect(Collectors.toMap(PullRequestRepository.Numbered::number, PullRequestRepository.Numbered::id));
    }

    @Override
    public List<StoredReview> reviews(Collection<Long> ids) {
        return reviews.findAllByIdWithPeople(ids).stream()
                .map(GitHubStoredWork::stored)
                .toList();
    }

    @Override
    public List<StoredRepository> repositories(Collection<Long> ids) {
        return repositories.findAllById(ids).stream()
                .map(GitHubStoredWork::stored)
                .toList();
    }

    @Override
    public Optional<Long> repositoryId(long serverId, long nativeId) {
        return repositories.findByNativeIdAndServerId(nativeId, serverId).map(Repository::getId);
    }

    @Override
    public boolean claimForIndex(long repositoryId) {
        return repositories.acquireIndexClaim(repositoryId).isPresent();
    }

    @Override
    public List<Reader> claimReaders(StoredRepository repository, long workspaceId) {
        return sources.claimReaders(repository.serverId(), repository.nativeId(), repository.path(), workspaceId);
    }

    @Override
    public boolean monitors(long workspaceId, long connectionId, long repositoryId, boolean available) {
        return repositories.isConnected(workspaceId, connectionId, repositoryId, available);
    }

    @Override
    public List<Monitored> monitored(long workspaceId) {
        var rows = sources.findMonitored(workspaceId);
        var read =
                repositories(rows.stream()
                                .map(GitHubStoredSourceRepository.MonitoredRow::repositoryId)
                                .distinct()
                                .toList())
                        .stream()
                        .collect(Collectors.toMap(StoredRepository::id, Function.identity()));
        return rows.stream()
                .map(row -> new Monitored(
                        row.monitorId(),
                        row.connectionId(),
                        row.path(),
                        Objects.requireNonNull(read.get(row.repositoryId()))))
                .toList();
    }

    static StoredReview stored(PullRequestReview review) {
        var pull = Objects.requireNonNull(review.getPullRequest());
        var state = StoredReview.State.valueOf(review.getState().name());
        return new StoredReview(
                Objects.requireNonNull(review.getId()),
                review.getNativeId(),
                Objects.requireNonNull(pull.getId()),
                pull.getAuthor(),
                review.getAuthor(),
                state,
                state,
                review.isDismissed(),
                review.getBody(),
                review.getCommitId(),
                review.getHtmlUrl(),
                review.isAuthoredTextErased(),
                review.getSubmittedAt(),
                review.getUpdatedAt());
    }

    private StoredIssue stored(Issue issue) {
        return new StoredIssue(
                work(issue),
                issue.getStateReason() == null ? null : issue.getStateReason().name(),
                issue.getIssueType() == null ? null : issue.getIssueType().getName(),
                issue.isLocked(),
                children(issue));
    }

    /** GitHub's own counts, or else those of the stored sub-issues. Without stored ones nothing is known. */
    private StoredIssue.@Nullable Children children(Issue issue) {
        var total = issue.getSubIssuesTotal();
        var completed = issue.getSubIssuesCompleted();
        if (total != null && completed != null) return new StoredIssue.Children(total, completed, "provider");
        var workspace = OrganizationJobs.currentWorkspace().orElse(null);
        if (workspace == null) return null;
        var stored = issues.countChildrenByParentIssueId(Objects.requireNonNull(issue.getId()), workspace);
        return stored.getTotal() == 0
                ? null
                : new StoredIssue.Children(stored.getTotal(), stored.getCompleted(), "children");
    }

    private static StoredChange stored(PullRequest pull, @Nullable HeadCheckRuns runs) {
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
                // GitHubClosingInventory asks GitHub for the list.
                null,
                checks(pull, runs));
    }

    private static List<ObjectNode> checks(PullRequest pull, @Nullable HeadCheckRuns runs) {
        return Stream.of(pull.getHeadRefOid(), pull.getHeadCheckSha(), runs == null ? null : runs.sha())
                .filter(Objects::nonNull)
                .distinct()
                .map(commit -> PullRequestChecksRecord.current(
                        commit,
                        pull.getHeadCheckState(),
                        pull.getHeadCheckSha(),
                        pull.getMergeStateStatus() != null && commit.equals(pull.getHeadRefOid())
                                ? pull.getMergeStateStatus().name()
                                : null,
                        runs))
                .toList();
    }

    private static StoredWork work(GitHubWork work) {
        return new StoredWork(
                Objects.requireNonNull(work.getId()),
                work.getNativeId(),
                stored(work.getRepository()),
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
                Objects.requireNonNull(repository.getId()),
                Objects.requireNonNull(repository.getServerId()),
                repository.getNativeId(),
                repository.getNameWithOwner(),
                repository.getHtmlUrl(),
                repository.getUpdatedAt() == null ? repository.getCreatedAt() : repository.getUpdatedAt());
    }
}
