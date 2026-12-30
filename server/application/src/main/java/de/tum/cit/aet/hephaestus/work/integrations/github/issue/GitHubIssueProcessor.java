package de.tum.cit.aet.hephaestus.work.integrations.github.issue;

import de.tum.cit.aet.hephaestus.work.integrations.github.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubMisfiledWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueTypeDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.github.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueWriter;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unified processor for GitHub issues, converting GitHubIssueDTO to Issue entities and
 * persisting them. Used by both the GraphQL sync service and webhook handlers.
 * <p>
 * Some sync operations (dependency sync, sub-issue sync) need "stub" issues for referential
 * integrity — e.g., a blocking issue that exists in the org but hasn't been synced yet. Use
 * {@link #processStub} for these; stubs carry minimal data, don't trigger domain events, and
 * are hydrated later by the full issue sync or webhook.
 */
@Service
public class GitHubIssueProcessor extends BaseGitHubProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueProcessor.class);

    private final IssueRepository issueRepository;
    private final IssueWriter issueWriter;
    private final PullRequestRepository pullRequestRepository;
    private final GitHubIssueTypeSyncService issueTypeSyncService;
    private final ApplicationEventPublisher eventPublisher;
    private final GitHubMisfiledWork misfiledWork;
    private final DeletedIssues deletedIssues;
    private final DeletedItems deletedItems;

    public GitHubIssueProcessor(
            IssueRepository issueRepository,
            IssueWriter issueWriter,
            PullRequestRepository pullRequestRepository,
            LabelRepository labelRepository,
            MilestoneRepository milestoneRepository,
            UserRepository userRepository,
            GitHubIssueTypeSyncService issueTypeSyncService,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher,
            GitHubMisfiledWork misfiledWork,
            DeletedIssues deletedIssues,
            DeletedItems deletedItems) {
        super(userRepository, labelRepository, milestoneRepository, gitHubUserProcessor);
        this.issueRepository = issueRepository;
        this.issueWriter = issueWriter;
        this.pullRequestRepository = pullRequestRepository;
        this.issueTypeSyncService = issueTypeSyncService;
        this.eventPublisher = eventPublisher;
        this.misfiledWork = misfiledWork;
        this.deletedIssues = deletedIssues;
        this.deletedItems = deletedItems;
    }

    /**
     * Whether this payload is a pull request rather than an issue. GitHub's REST issue payloads carry
     * {@code pull_request} for a pull request, and issues and pull requests share one number space per
     * repository, so a number this repository already stores as a pull request is not an issue either.
     * The stored check reads current state only; it does not lock against a pull request written
     * concurrently. The payload's issue id is never a pull request id.
     */
    private boolean namesPullRequest(GitHubIssueDTO dto, ProcessingContext context) {
        if (dto.isPullRequest()) return true;
        Repository repository = context.repository();
        return repository != null
                && pullRequestRepository
                        .findByRepositoryIdAndNumber(repository.getId(), dto.number())
                        .isPresent();
    }

    /**
     * Process a GitHub issue DTO and persist it as an Issue entity.
     * Publishes appropriate domain events based on what changed.
     * <p>
     * Use this method for real issue data from webhooks or full sync operations.
     * For creating placeholder issues (e.g., for dependency relationships),
     * use {@link #processStub} instead.
     */
    @Transactional
    public @Nullable Issue process(GitHubIssueDTO dto, ProcessingContext context) {
        Processed processed = processInternal(dto, context, true, true);
        return processed == null ? null : processed.issue();
    }

    /** The stored issue after a payload; {@code superseded} when the payload is older than the stored issue. */
    private record Processed(Issue issue, boolean superseded) {}

    /**
     * Process a GitHub issue DTO as a "stub" entity for referential integrity. Does NOT publish
     * domain events. Used for placeholder issues needed for relationships (blocking issues,
     * parent issues) or when comment webhooks arrive before the issue/PR webhook; the stub is
     * later hydrated with full data by the real issue webhook or scheduled sync.
     *
     * @param dto     the issue DTO (may have incomplete data)
     * @param context the processing context
     * @return the created or updated Issue entity, or null if creation failed
     */
    @Transactional
    public @Nullable Issue processStub(GitHubIssueDTO dto, ProcessingContext context) {
        Processed processed = processInternal(dto, context, false, false);
        return processed == null ? null : processed.issue();
    }

    /**
     * Uses atomic upsert to prevent race conditions when concurrent threads (e.g., multiple provider inbox
     * consumers or webhook handlers) process the same issue.
     *
     * @param dto           the issue DTO
     * @param context       the processing context
     * @param publishEvents whether to publish domain events (false for stubs)
     * @param emitDerivedEvents whether to derive update and close events from the mirror; an explicit
     *                          close publishes its own lifecycle event
     * @return the created or updated Issue entity
     */
    private @Nullable Processed processInternal(
            GitHubIssueDTO dto, ProcessingContext context, boolean publishEvents, boolean emitDerivedEvents) {
        // Use getDatabaseId() which falls back to id for webhook payloads
        Long dbId = dto.getDatabaseId();
        if (dbId == null) {
            log.warn("Skipped issue processing: reason=missingDatabaseId, issueNumber={}", dto.number());
            return null;
        }

        Repository repository = Objects.requireNonNull(context.repository(), "Issue processing requires a repository");
        Long providerId = Objects.requireNonNull(context.providerId(), "Issue processing requires a provider");
        if (!providerId.equals(repository.getProviderId())) return null;
        if (namesPullRequest(dto, context)) {
            log.debug("Skipped issue processing: reason=pullRequest, issueNumber={}", dto.number());
            return null;
        }

        if (deletedItems.contains(repository.getId(), DeletedItemKind.ISSUE, dbId)) {
            log.debug("Skipped issue processing: reason=deletedOnGitHub, issueNumber={}", dto.number());
            return null;
        }

        if (misfiledWork.relocate(repository, providerId, dbId, dto.number(), "ISSUE", ScmItemEvents.ISSUE)
                == GitHubMisfiledWork.Outcome.SKIPPED) return null;

        // Compare by natural key (repository_id, number), not dbId — the same issue can arrive
        // with different provider IDs from different sources.
        // The row lock makes the compare with the stored updated_at and the write after it one step.
        issueRepository.lockByRepositoryIdAndNumber(repository.getId(), dto.number());
        Optional<Issue> existingOpt = issueRepository.findByRepositoryIdAndNumber(repository.getId(), dto.number());
        boolean isNew = existingOpt.isEmpty();
        boolean opening = publishEvents && "opened".equals(context.webhookAction());

        // An older payload would restore older work and record it as new (sync-lifecycle.mdx).
        if (!isNew
                && ProviderStateVersion.refuses(
                        dto.updatedAt(),
                        existingOpt.get().getUpdatedAt(),
                        context.isSync(),
                        context.observedAt(),
                        existingOpt.get().getLastSyncAt())) {
            log.debug(
                    "Skipped stale issue update: issueId={}, existingUpdatedAt={}, dtoUpdatedAt={}",
                    existingOpt.get().getId(),
                    existingOpt.get().getUpdatedAt(),
                    dto.updatedAt());
            Issue stored = existingOpt.get();
            if (opening) offerOpening(stored, context);
            return new Processed(stored, true);
        }

        // Resolve related entities BEFORE the upsert
        User author = dto.author() != null ? findOrCreateAuthor(dto.author(), providerId) : null;
        Milestone milestone = dto.milestone() != null ? findOrCreateMilestone(dto.milestone(), repository) : null;
        IssueType issueType = null;
        if (dto.issueType() != null && repository.getOrganization() != null) {
            issueType = findOrCreateIssueType(dto.issueType(), repository.getOrganization());
        }

        Instant now = Instant.now();
        var write = issueWriter.writeStableNumber(new IssueWriter.Snapshot(
                dbId,
                repository,
                dto.number(),
                Objects.requireNonNullElse(sanitize(dto.title()), ""),
                sanitize(dto.body()),
                Objects.requireNonNull(convertState(dto.state()), "Issue state is required"),
                dto.state(),
                stateReasonName(dto.stateReason()),
                dto.htmlUrl(),
                dto.locked(),
                dto.closedAt(),
                dto.commentsCount(),
                now,
                dto.createdAt(),
                dto.updatedAt(),
                author != null ? author.getId() : null,
                milestone != null ? milestone.getId() : null,
                issueType != null ? issueType.getId() : null));

        Issue issue = write.stored()
                .orElseThrow(() -> new IllegalStateException("Issue not found after upsert: repositoryId="
                        + repository.getId()
                        + ", number="
                        + dto.number()));

        if (!write.applied()) {
            if (opening) offerOpening(issue, context);
            return new Processed(issue, true);
        }

        // ManyToMany relationships (labels, assignees) can't be handled by the native upsert.
        boolean relationshipsChanged = updateRelationships(dto, issue, repository, providerId);

        if (relationshipsChanged) {
            issue = issueRepository.save(issue);
        }

        if (publishEvents) {
            if (isNew) {
                eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(
                        ScmEventPayload.IssueData.from(issue), EventContext.from(context)));
                log.debug("Created issue: issueId={}, issueNumber={}", dbId, dto.number());

                // Emit lifecycle events for issues that arrived already closed during sync.
                // Skipped when called from processClosed() which emits its own IssueClosed event.
                if (emitDerivedEvents && issue.getState() == Issue.State.CLOSED) {
                    String stateReason = dto.stateReason() != null ? dto.stateReason() : "completed";
                    eventPublisher.publishEvent(new ScmDomainEvent.IssueClosed(
                            ScmEventPayload.IssueData.from(issue), stateReason, EventContext.from(context)));
                    log.debug("Emitted IssueClosed for already-closed issue: issueId={}", dbId);
                }
            } else if (opening) {
                offerOpening(issue, context);
            } else if (emitDerivedEvents) {
                Set<String> changedFields = computeChangedFields(existingOpt.get(), issue);
                if (!changedFields.isEmpty() || relationshipsChanged) {
                    if (relationshipsChanged) {
                        changedFields.add("relationships");
                    }
                    eventPublisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                            ScmEventPayload.IssueData.from(issue), changedFields, EventContext.from(context)));
                    log.debug("Updated issue: issueId={}, changedFields={}", dbId, changedFields);
                }
            }
        } else if (isNew) {
            log.debug("Created stub issue (no event): issueId={}, issueNumber={}", dbId, dto.number());
        }

        return new Processed(issue, false);
    }

    private void offerOpening(Issue issue, ProcessingContext context) {
        if (issue.getState() != Issue.State.OPEN || issue.getDeletedAt() != null) return;
        eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(
                ScmEventPayload.IssueData.from(issue),
                EventContext.from(context).withoutReport()));
    }

    /**
     * Updates ManyToMany relationships (labels, assignees) that can't be handled by the atomic upsert.
     *
     * @return true if any relationships were changed
     */
    private boolean updateRelationships(GitHubIssueDTO dto, Issue issue, Repository repository, Long providerId) {
        boolean assigneesChanged = updateAssignees(
                Objects.requireNonNullElse(dto.assignees(), List.of()), issue.getAssignees(), providerId);
        boolean labelsChanged =
                updateLabels(Objects.requireNonNullElse(dto.labels(), List.of()), issue.getLabels(), repository);
        return assigneesChanged || labelsChanged;
    }

    /**
     * What this delivery moved, in the field vocabulary {@code ScmDomainEvent.IssueUpdated} carries.
     * Reports every field the mirror tracks rather than only the review-relevant ones: which of them are
     * worth a review is the review pipeline's decision, and which are worth a cache eviction is the
     * conversation's, so narrowing here would silently answer both questions at once.
     */
    private Set<String> computeChangedFields(Issue oldIssue, Issue newIssue) {
        Set<String> changedFields = new HashSet<>();

        if (!Objects.equals(oldIssue.getTitle(), newIssue.getTitle())) {
            changedFields.add("title");
        }
        if (!Objects.equals(oldIssue.getBody(), newIssue.getBody())) {
            changedFields.add("body");
        }
        if (oldIssue.getState() != newIssue.getState()) {
            changedFields.add("state");
        }
        if (!Objects.equals(oldIssue.getStateReason(), newIssue.getStateReason())) {
            changedFields.add("stateReason");
        }
        if (!Objects.equals(oldIssue.getCommentsCount(), newIssue.getCommentsCount())) {
            changedFields.add("commentsCount");
        }
        if (oldIssue.isLocked() != newIssue.isLocked()) {
            changedFields.add("locked");
        }
        if (!Objects.equals(oldIssue.getClosedAt(), newIssue.getClosedAt())) {
            changedFields.add("closedAt");
        }
        if (!Objects.equals(oldIssue.getCreatedAt(), newIssue.getCreatedAt())) {
            changedFields.add("createdAt");
        }
        if (!Objects.equals(oldIssue.getMilestone(), newIssue.getMilestone())) {
            changedFields.add("milestone");
        }
        if (!Objects.equals(oldIssue.getIssueType(), newIssue.getIssueType())) {
            changedFields.add("issueType");
        }

        return changedFields;
    }

    @Transactional
    public @Nullable Issue processTyped(
            GitHubIssueDTO issueDto, GitHubIssueTypeDTO typeDto, ProcessingContext context) {
        Processed processed = processInternal(issueDto, context, true, true);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (processed.superseded()) return issue;

        var repository = issue.getRepository();
        Organization organization = repository == null ? null : repository.getOrganization();
        if (typeDto != null && organization != null) {
            IssueType issueType = findOrCreateIssueType(typeDto, organization);
            if (issueType != null) {
                issue.setIssueType(issueType);
                issue = issueRepository.save(issue);
                eventPublisher.publishEvent(new ScmDomainEvent.IssueTyped(
                        ScmEventPayload.IssueData.from(issue),
                        ScmEventPayload.IssueTypeData.from(issueType),
                        EventContext.from(context)));
                log.debug("Updated issue type: issueId={}, issueTypeName={}", issue.getId(), issueType.getName());
            }
        }

        return issue;
    }

    @Transactional
    public @Nullable Issue processUntyped(GitHubIssueDTO issueDto, ProcessingContext context) {
        Processed processed = processInternal(issueDto, context, true, true);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (processed.superseded()) return issue;

        IssueType previousType = issue.getIssueType();
        if (previousType != null) {
            issue.setIssueType(null);
            issue = issueRepository.save(issue);
            eventPublisher.publishEvent(new ScmDomainEvent.IssueUntyped(
                    ScmEventPayload.IssueData.from(issue),
                    ScmEventPayload.IssueTypeData.from(previousType),
                    EventContext.from(context)));
            log.debug("Removed issue type: issueId={}, previousTypeName={}", issue.getId(), previousType.getName());
        }

        return issue;
    }

    @Transactional
    public @Nullable Issue processClosed(GitHubIssueDTO issueDto, ProcessingContext context) {
        Processed processed = processInternal(issueDto, context, true, false);
        if (processed == null) return null;
        Issue issue = processed.issue();
        // A first close that arrives after a later edit still records its occasion; a redelivery records none.
        if (issue.getState() != Issue.State.CLOSED) return issue;
        String stateReason = issueDto.stateReason() != null ? issueDto.stateReason() : "completed";
        eventPublisher.publishEvent(new ScmDomainEvent.IssueClosed(
                ScmEventPayload.IssueData.from(issue), stateReason, EventContext.from(context)));
        log.debug("Closed issue: issueId={}, stateReason={}", issue.getId(), stateReason);
        return issue;
    }

    @Transactional
    public @Nullable Issue processReopened(GitHubIssueDTO issueDto, ProcessingContext context) {
        Processed processed = processInternal(issueDto, context, true, true);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (issue.getState() != Issue.State.OPEN) return issue;
        eventPublisher.publishEvent(new ScmDomainEvent.IssueReopened(
                ScmEventPayload.IssueData.from(issue),
                EventContext.from(context)
                        .withSourceKey(ScmEventIdentity.transition(issue.getId(), "reopened", issueDto.updatedAt()))));
        log.debug("Reopened issue: issueId={}", issue.getId());
        return issue;
    }

    @Transactional
    public @Nullable Issue processLabeled(GitHubIssueDTO issueDto, GitHubLabelDTO labelDto, ProcessingContext context) {
        Processed processed = processInternal(issueDto, context, true, true);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (processed.superseded()) return issue;
        Label label = findOrCreateLabel(
                labelDto, Objects.requireNonNull(context.repository(), "Issue event requires a repository"));
        if (label != null) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueLabeled(
                    ScmEventPayload.IssueData.from(issue),
                    ScmEventPayload.LabelData.from(label),
                    EventContext.from(context)));
            log.debug("Labeled issue: issueId={}, labelName={}", issue.getId(), label.getName());
        }
        return issue;
    }

    @Transactional
    public @Nullable Issue processUnlabeled(
            GitHubIssueDTO issueDto, GitHubLabelDTO labelDto, ProcessingContext context) {
        Processed processed = processInternal(issueDto, context, true, true);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (processed.superseded()) return issue;
        Label label = findOrCreateLabel(
                labelDto, Objects.requireNonNull(context.repository(), "Issue event requires a repository"));
        if (label != null) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueUnlabeled(
                    ScmEventPayload.IssueData.from(issue),
                    ScmEventPayload.LabelData.from(label),
                    EventContext.from(context)));
            log.debug("Unlabeled issue: issueId={}, labelName={}", issue.getId(), label.getName());
        }
        return issue;
    }

    // GitHub sends transfers to the source repository; upserting that payload would recreate an issue that left.
    // Tombstones retain source ids referenced by items, feedback, and activity.
    @Transactional
    public void processTransferred(GitHubIssueDTO issueDto, ProcessingContext context) {
        if (namesPullRequest(issueDto, context)) return;
        issueRepository
                .findByRepositoryIdAndNumber(
                        Objects.requireNonNull(context.repository(), "Issue event requires a repository")
                                .getId(),
                        issueDto.number())
                .ifPresent(issue -> {
                    if (issue.getDeletedAt() != null) {
                        return;
                    }
                    issue.setDeletedAt(Instant.now());
                    issueRepository.save(issue);
                    log.info(
                            "Tombstoned transferred issue: issueId={}, number={}, repoId={}",
                            issue.getId(),
                            issueDto.number(),
                            Objects.requireNonNull(context.repository(), "Issue event requires a repository")
                                    .getId());
                });
    }

    /** Deletes the issue and remembers its ID, so no later delivery stores the issue again. */
    @Transactional
    public void processDeleted(GitHubIssueDTO issueDto, ProcessingContext context) {
        if (namesPullRequest(issueDto, context)) return;
        Long nativeId = issueDto.getDatabaseId();
        if (nativeId != null) {
            deletedItems.add(
                    Objects.requireNonNull(context.repository(), "Issue event requires a repository")
                            .getId(),
                    DeletedItemKind.ISSUE,
                    List.of(nativeId));
        }
        // With synthetic PKs, we cannot use deleteById(nativeId) because the PK is
        // auto-generated and differs from the native provider ID. Look up by natural key instead.
        issueRepository
                .findByRepositoryIdAndNumber(
                        Objects.requireNonNull(context.repository(), "Issue event requires a repository")
                                .getId(),
                        issueDto.number())
                .ifPresent(issue -> {
                    deletedIssues.erase(issue, EventContext.from(context));
                    log.info("Deleted issue: issueId={}, number={}", issue.getId(), issueDto.number());
                });
    }

    /**
     * Issues cannot be MERGED - only PRs can. This only handles OPEN/CLOSED.
     */
    private Issue.@Nullable State convertState(@Nullable String state) {
        if (state == null) {
            return Issue.State.OPEN;
        }
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "CLOSED" -> Issue.State.CLOSED;
            default -> Issue.State.OPEN;
        };
    }

    /**
     * Returns UNKNOWN for unrecognized values, rather than null or throwing, to preserve data
     * integrity.
     */
    private static Issue.@Nullable StateReason convertStateReason(@Nullable String stateReason) {
        if (stateReason == null) {
            return null;
        }
        return switch (stateReason.toUpperCase(Locale.ROOT)) {
            case "COMPLETED" -> Issue.StateReason.COMPLETED;
            case "DUPLICATE" -> Issue.StateReason.DUPLICATE;
            case "REOPENED" -> Issue.StateReason.REOPENED;
            case "NOT_PLANNED" -> Issue.StateReason.NOT_PLANNED;
            default -> Issue.StateReason.UNKNOWN;
        };
    }

    /** The issue type of the issue's own organization: the same node id in another organization is another row. */
    private @Nullable IssueType findOrCreateIssueType(GitHubIssueTypeDTO dto, Organization organization) {
        if (dto.nodeId() == null || dto.name() == null) {
            return null;
        }
        return issueTypeSyncService.findOrCreateFromWebhook(
                dto.nodeId(),
                dto.name(),
                dto.description(),
                dto.color(),
                dto.isEnabled() != null ? dto.isEnabled() : true,
                organization);
    }

    private static @Nullable String stateReasonName(@Nullable String stateReason) {
        Issue.StateReason converted = convertStateReason(stateReason);
        return converted == null ? null : converted.name();
    }
}
