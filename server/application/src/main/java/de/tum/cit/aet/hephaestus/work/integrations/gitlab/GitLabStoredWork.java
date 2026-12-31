package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.Note;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.discussion.NoteRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.GitLabLabel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredWork;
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
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

/** The issues, merge requests and reviews that evidence reads of GitLab. */
@Component
@RequiredArgsConstructor
class GitLabStoredWork implements ToolStoredWork, ToolStoredRepositories {
    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;
    private final ApprovalRepository approvals;
    private final NoteRepository notes;
    private final ProjectRepository projects;
    private final ConnectedProjectRepository connected;
    private final GitLabStoredSourceRepository sources;

    @Override
    public Optional<StoredRevision> revision(long id) {
        return issues.findRevision(id).or(() -> mergeRequests.findRevision(id));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StoredIssue> issue(long id) {
        return issues.findForEvidence(id).map(this::stored);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StoredChange> change(long id) {
        return mergeRequests.findForEvidence(id).map(this::stored);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredIssue> closedBy(long changeId) {
        return issues.findClosedBy(changeId).stream().map(this::stored).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredIssue> issues(long repositoryId, Collection<Integer> numbers) {
        return issues.findNumbered(repositoryId, numbers).stream()
                .map(this::stored)
                .toList();
    }

    /** GitLab numbers issues and merge requests apart. */
    @Override
    public Map<Integer, Long> changesNumbered(long repositoryId, Collection<Integer> numbers) {
        return Map.of();
    }

    @Override
    public List<StoredReview> reviews(Collection<Long> ids) {
        return Stream.concat(
                        approvals.findForEvidence(ids).stream().map(GitLabStoredWork::approval),
                        notes.findStarting(ids).stream().map(GitLabStoredWork::remark))
                .toList();
    }

    @Override
    public List<StoredRepository> repositories(Collection<Long> ids) {
        return projects.findAllById(ids).stream().map(GitLabStoredWork::stored).toList();
    }

    @Override
    public Optional<Long> repositoryId(long providerId, long nativeId) {
        return projects.findByProviderIdAndNativeId(providerId, nativeId).map(Project::getId);
    }

    @Override
    public boolean claimForIndex(long repositoryId) {
        return projects.acquireIndexClaim(repositoryId).isPresent();
    }

    @Override
    public List<Reader> claimReaders(StoredRepository repository, @Nullable Long workspaceId) {
        return sources.claimReaders(repository.providerId(), repository.nativeId(), repository.path(), workspaceId);
    }

    @Override
    public boolean monitors(long workspaceId, long connectionId, long repositoryId, boolean available) {
        return available
                ? connected.existsAvailable(workspaceId, connectionId, repositoryId)
                : connected
                        .findIdCovering(workspaceId, connectionId, repositoryId)
                        .isPresent();
    }

    @Override
    public List<Monitored> monitored(long workspaceId) {
        var rows = sources.findMonitored(workspaceId);
        var read =
                repositories(rows.stream()
                                .map(GitLabStoredSourceRepository.MonitoredRow::repositoryId)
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

    /** GitLab keeps no commit for an approval, and gives it no id and no page of its own. */
    static StoredReview approval(Approval approval) {
        var change = approval.getMergeRequest();
        boolean withdrawn = approval.getWithdrawnAt() != null;
        return new StoredReview(
                approval.getId(),
                approval.getId(),
                change.getId(),
                change.getAuthor(),
                approval.getUser(),
                withdrawn ? StoredReview.State.DISMISSED : StoredReview.State.APPROVED,
                StoredReview.State.APPROVED,
                withdrawn,
                null,
                null,
                change.getWebUrl(),
                false,
                approval.getApprovedAt(),
                withdrawn ? approval.getWithdrawnAt() : approval.getApprovedAt());
    }

    /**
     * GitLab keeps a request for changes only as the state of the reviewer, so it has no item, and the native id of the
     * person names it.
     */
    static StoredReview requestedChanges(Reviewer reviewer) {
        var change = reviewer.getMergeRequest();
        return new StoredReview(
                null,
                reviewer.getUser().getNativeId(),
                change.getId(),
                change.getAuthor(),
                reviewer.getUser(),
                StoredReview.State.CHANGES_REQUESTED,
                StoredReview.State.CHANGES_REQUESTED,
                false,
                null,
                null,
                change.getWebUrl(),
                false,
                reviewer.getStateChangedAt(),
                reviewer.getStateChangedAt());
    }

    /**
     * The review that a person began with {@code start}, the first note of a discussion on the changes. Its words are in
     * the line comments, so the review does not repeat them.
     */
    static StoredReview remark(Note start) {
        var change = Objects.requireNonNull(start.getMergeRequest());
        return new StoredReview(
                Objects.requireNonNull(start.getDiscussion()).getId(),
                start.getNativeId(),
                change.getId(),
                change.getAuthor(),
                start.getAuthor(),
                StoredReview.State.COMMENTED,
                StoredReview.State.COMMENTED,
                false,
                null,
                start.getCommitSha(),
                start.getWebUrl(),
                start.isAuthoredTextErased(),
                start.getCreatedAt(),
                start.getUpdatedAt());
    }

    private StoredIssue stored(GitLabIssue issue) {
        return new StoredIssue(
                new StoredWork(
                        issue.getId(),
                        issue.getNativeId(),
                        stored(issue.getProject()),
                        issue.getIid(),
                        issue.getWebUrl(),
                        issue.getTitle(),
                        issue.getDescription(),
                        issue.getState() == null
                                ? null
                                : issue.getState() == GitLabIssue.State.CLOSED
                                        ? StoredWork.State.CLOSED
                                        : StoredWork.State.OPEN,
                        issue.getAuthor(),
                        List.copyOf(issue.getAssignees()),
                        issue.getLabels().stream().map(GitLabLabel::getName).toList(),
                        issue.getMilestone() == null
                                ? null
                                : issue.getMilestone().getTitle(),
                        issue.isAuthoredTextErased(),
                        issue.getCreatedAt(),
                        issue.getUpdatedAt(),
                        issue.getClosedAt(),
                        issue.getDeletedAt(),
                        issue.getLastSyncAt()),
                reason(issue),
                issue.getType(),
                false,
                children(issue),
                issue.getParentIssue() == null ? null : issue.getParentIssue().getId());
    }

    private static @Nullable String reason(GitLabIssue issue) {
        if (issue.getState() != GitLabIssue.State.CLOSED) return null;
        return issue.isClosedAsDuplicate() ? "DUPLICATE" : "COMPLETED";
    }

    private StoredIssue.@Nullable Children children(GitLabIssue issue) {
        var total = issue.getChildItemsTotal();
        var closed = issue.getChildItemsClosed();
        if (total != null && closed != null) return new StoredIssue.Children(total, closed, "provider");
        var stored = issues.countChildren(issue.getId());
        return stored.getTotal() == 0
                ? null
                : new StoredIssue.Children(stored.getTotal(), stored.getClosed(), "children");
    }

    @Nullable
    ReviewDecision decision(MergeRequest change) {
        return GitLabGeneralWords.reviewDecision(
                change.getDetailedMergeStatus(), change.isChangesRequested(), change.getApproved());
    }

    private StoredChange stored(MergeRequest change) {
        var decision = decision(change);
        var state = change.getState();
        return new StoredChange(
                new StoredWork(
                        change.getId(),
                        change.getNativeId(),
                        stored(change.getProject()),
                        change.getIid(),
                        change.getWebUrl(),
                        change.getTitle(),
                        change.getDescription(),
                        state == null
                                ? null
                                : switch (state) {
                                    case OPENED, LOCKED -> StoredWork.State.OPEN;
                                    case CLOSED -> StoredWork.State.CLOSED;
                                    case MERGED -> StoredWork.State.MERGED;
                                },
                        change.getAuthor(),
                        List.copyOf(change.getAssignees()),
                        change.getLabels().stream().map(GitLabLabel::getName).toList(),
                        change.getMilestone() == null
                                ? null
                                : change.getMilestone().getTitle(),
                        change.isAuthoredTextErased(),
                        change.getCreatedAt(),
                        change.getUpdatedAt(),
                        change.getClosedAt(),
                        change.getDeletedAt(),
                        change.getLastSyncAt()),
                change.getBaseSha(),
                change.getHeadSha(),
                change.getTargetBranch(),
                change.getSourceBranch(),
                change.isDraft(),
                change.isMerged(),
                change.getMergedAt(),
                change.getMergeUser(),
                change.getAdditions() == null || change.getDeletions() == null || change.getChangedFiles() == null
                        ? null
                        : new StoredChange.Counts(
                                change.getAdditions(), change.getDeletions(), change.getChangedFiles()),
                decision == null ? null : decision.name(),
                change.currentClosingIssuesListed(),
                Stream.of(change.getHeadSha(), change.getHeadPipelineSha())
                        .filter(Objects::nonNull)
                        .distinct()
                        .map(commit -> checks(change, commit))
                        .toList());
    }

    private static ObjectNode checks(MergeRequest change, String commit) {
        return PullRequestChecksRecord.current(
                commit,
                GitLabGeneralWords.checks(change.getHeadPipelineSha(), change.getHeadPipelineStatus()),
                change.getHeadPipelineSha(),
                commit.equals(change.getHeadSha())
                        ? GitLabGeneralWords.mergeState(change.getDetailedMergeStatus())
                        : null);
    }

    private static StoredRepository stored(Project project) {
        return new StoredRepository(
                project.getId(),
                project.getProviderId(),
                project.getNativeId(),
                project.getPathWithNamespace(),
                project.getWebUrl(),
                null);
    }
}
