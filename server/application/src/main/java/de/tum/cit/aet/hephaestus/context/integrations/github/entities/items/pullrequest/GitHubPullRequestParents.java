package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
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

    public GitHubPullRequestParents(
            PullRequestRepository pullRequestRepository,
            LabelRepository labelRepository,
            MilestoneRepository milestoneRepository,
            ProviderUserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor) {
        super(userRepository, labelRepository, milestoneRepository, gitHubUserProcessor);
        this.pullRequestRepository = pullRequestRepository;
    }

    /**
     * The pull request that a delivered review or review comment is on, stored as far as the delivery states it. Its own
     * event or the next sync brings the rest: until then {@link PullRequest#countsKnown} is false. No event is published.
     *
     */
    @Transactional
    public PullRequest store(GitHubPullRequestDTO dto, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository(), "A parent requires a repository");
        Long serverId = Objects.requireNonNull(context.serverId(), "A parent requires a provider");
        PullRequest stored = lockStored(repository, dto.number());
        if (stored == null) return create(dto, dto.getDatabaseId(), repository, serverId);
        if (stored.getNativeId() == null) stored.setNativeId(dto.getDatabaseId());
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
     * the pull request as an issue and has no branches to complete a stored one with. The id in it is not the id of
     * the pull request, so a new row has none until a payload of the pull request brings it.
     */
    @Transactional
    public PullRequest store(GitHubIssueDTO dto, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository(), "A parent requires a repository");
        Long serverId = Objects.requireNonNull(context.serverId(), "A parent requires a provider");
        PullRequest stored = lockStored(repository, dto.number());
        return stored != null ? stored : create(GitHubPullRequestDTO.fromIssue(dto), null, repository, serverId);
    }

    private @Nullable PullRequest lockStored(Repository repository, int number) {
        return pullRequestRepository
                .findForUpdateByRepositoryIdAndNumber(repository.getId(), number)
                .orElse(null);
    }

    private PullRequest create(
            GitHubPullRequestDTO dto, @Nullable Long nativeId, Repository repository, Long serverId) {
        PullRequest pr = new PullRequest();
        pr.setNativeId(nativeId);
        pr.setServerId(serverId);
        pr.setRepository(repository);
        pr.setNumber(dto.number());
        pr.setHtmlUrl(dto.htmlUrl());
        pr.setCreatedAt(dto.createdAt());
        pr.setUpdatedAt(dto.updatedAt());
        pr.setLocked(dto.locked());
        pr.setCommentsCount(dto.commentsCount());
        pr.setLastSyncAt(Instant.now());
        setWork(pr, dto);
        if (dto.author() != null) pr.setAuthor(findOrCreateAuthor(dto.author(), serverId));
        if (dto.milestone() != null) pr.setMilestone(findOrCreateMilestone(dto.milestone(), repository));
        updateAssignees(dto.assignees(), pr.getAssignees(), serverId);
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
        if (dto.isDraft() != null) pr.setDraft(dto.isDraft());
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
