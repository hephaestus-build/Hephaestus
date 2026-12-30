package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import de.tum.cit.aet.hephaestus.work.integrations.github.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubMisfiledWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stores the pull request that a delivery about something else names: a review, a review comment or a comment. */
@Slf4j
@Service
public class GitHubPullRequestParents extends BaseGitHubProcessor {

    private final PullRequestRepository pullRequestRepository;
    private final GitHubMisfiledWork misfiledWork;

    public GitHubPullRequestParents(
            PullRequestRepository pullRequestRepository,
            LabelRepository labelRepository,
            MilestoneRepository milestoneRepository,
            UserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            GitHubMisfiledWork misfiledWork) {
        super(userRepository, labelRepository, milestoneRepository, gitHubUserProcessor);
        this.pullRequestRepository = pullRequestRepository;
        this.misfiledWork = misfiledWork;
    }

    /**
     * The pull request that a delivered review or review comment is on, stored as far as the delivery states it. Its own
     * event or the next sync brings the rest: until then {@link PullRequest#countsKnown} is false. No event is published.
     *
     * @return null when GitHub's id is missing, or another repository holds it
     */
    @Transactional
    public @Nullable PullRequest store(GitHubPullRequestDTO dto, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository(), "A parent requires a repository");
        Long providerId = Objects.requireNonNull(context.providerId(), "A parent requires a provider");
        PullRequest stored = lockStored(repository, dto.number());
        Long nativeId = dto.getDatabaseId();
        if (stored == null && nativeId != null) {
            // A row filed under another repository holds the pull request's id, and a new row would collide with it.
            var relocation = misfiledWork.relocate(
                    repository, providerId, nativeId, dto.number(), "PULL_REQUEST", ScmItemEvents.PULL_REQUEST);
            if (relocation == GitHubMisfiledWork.Outcome.SKIPPED) return null;
            if (relocation == GitHubMisfiledWork.Outcome.MOVED) stored = lockStored(repository, dto.number());
        }
        if (stored == null) return create(dto, repository, providerId);
        if (stored.getHeadRefOid() == null && !ProviderStateVersion.isOlder(dto.updatedAt(), stored.getUpdatedAt())) {
            // A comment stored the pull request without its branches, and a review without them has no version. The
            // update time stays: if it is before this payload, an event or a sync with the time of the payload still
            // completes the row.
            setWork(stored, dto);
            return pullRequestRepository.save(stored);
        }
        return stored;
    }

    /**
     * As {@link #store(GitHubPullRequestDTO, ProcessingContext)}, for a comment in the conversation, which names
     * the pull request as an issue and has no branches to complete a stored one with. A new row keeps the id of that
     * issue until the next payload of the pull request replaces it.
     */
    @Transactional
    public @Nullable PullRequest store(GitHubIssueDTO dto, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository(), "A parent requires a repository");
        Long providerId = Objects.requireNonNull(context.providerId(), "A parent requires a provider");
        PullRequest stored = lockStored(repository, dto.number());
        return stored != null ? stored : create(GitHubPullRequestDTO.fromIssue(dto), repository, providerId);
    }

    private @Nullable PullRequest lockStored(Repository repository, int number) {
        return pullRequestRepository
                .findForUpdateByRepositoryIdAndNumber(repository.getId(), number)
                .orElse(null);
    }

    private @Nullable PullRequest create(GitHubPullRequestDTO dto, Repository repository, Long providerId) {
        Long nativeId = dto.getDatabaseId();
        if (nativeId == null) {
            log.warn("Skipped the parent of a delivery: reason=missingDatabaseId, prNumber={}", dto.number());
            return null;
        }
        PullRequest pr = new PullRequest();
        pr.setNativeId(nativeId);
        pr.setProviderId(providerId);
        pr.setRepository(repository);
        pr.setNumber(dto.number());
        pr.setHtmlUrl(dto.htmlUrl());
        pr.setCreatedAt(dto.createdAt());
        pr.setUpdatedAt(dto.updatedAt());
        pr.setLocked(dto.locked());
        pr.setCommentsCount(dto.commentsCount());
        pr.setLastSyncAt(Instant.now());
        setWork(pr, dto);
        if (dto.author() != null) pr.setAuthor(findOrCreateAuthor(dto.author(), providerId));
        if (dto.milestone() != null) pr.setMilestone(findOrCreateMilestone(dto.milestone(), repository));
        updateAssignees(dto.assignees(), pr.getAssignees(), providerId);
        updateLabels(dto.labels(), pr.getLabels(), repository);
        PullRequest saved = pullRequestRepository.save(pr);
        log.info(
                "Stored a pull request from a delivery about it: prId={}, prNumber={}, repoName={}",
                saved.getId(),
                saved.getNumber(),
                repository.getNameWithOwner());
        return saved;
    }

    /** The work as the payload states it: all of the work that the version of a review names. */
    private void setWork(PullRequest pr, GitHubPullRequestDTO dto) {
        // A trigger discards the words of an erased author, but this entity would carry them into the retained
        // evidence.
        if (!pr.isAuthoredTextErased()) {
            pr.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
            pr.setBody(sanitize(dto.body()));
        }
        pr.setState(GitHubPullRequestProcessor.convertState(dto.state()));
        pr.observeNativeState(dto.state(), Instant.now());
        pr.setDraft(dto.isDraft());
        pr.setMerged(dto.isMerged());
        pr.setMergedAt(dto.mergedAt());
        pr.setClosedAt(dto.closedAt());
        if (dto.head() != null) {
            pr.setHeadRefName(dto.head().ref());
            pr.setHeadRefOid(dto.head().sha());
        }
        if (dto.base() != null) {
            pr.setBaseRefName(dto.base().ref());
            pr.setBaseRefOid(dto.base().sha());
        }
    }
}
