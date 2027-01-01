package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmWorkItemIndex;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.Milestone;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unified processor for GitHub pull requests.
 * <p>
 * This service handles the conversion of GitHubPullRequestDTO to PullRequest
 * entities,
 * persists them, and publishes appropriate domain events. It's used by both
 * the GraphQL sync service and webhook handlers.
 * <p>
 * <b>Design Principles:</b>
 * <ul>
 * <li>Single processing path for all data sources (sync and webhooks)</li>
 * <li>Idempotent operations via upsert pattern</li>
 * <li>Domain events published for reactive feature development</li>
 * <li>Works exclusively with DTOs for complete field coverage</li>
 * </ul>
 */
@Service
public class GitHubPullRequestProcessor extends BaseGitHubProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestProcessor.class);

    private static final Set<Class<? extends ScmDomainEvent.PullRequestEvent>> CLOSED =
            Set.of(ScmDomainEvent.PullRequestClosed.class, ScmDomainEvent.PullRequestMerged.class);

    private final PullRequestRepository pullRequestRepository;
    private final PullRequestWriter writer;
    private final IssueRepository issueRepository;
    private final CommitRepository commitRepository;
    private final CommitAuthorResolver commitAuthorResolver;
    private final ScmWorkItemIndex index;
    private final ApplicationEventPublisher eventPublisher;
    private final TeamRepository teamRepository;

    public GitHubPullRequestProcessor(
            PullRequestRepository pullRequestRepository,
            PullRequestWriter writer,
            IssueRepository issueRepository,
            CommitRepository commitRepository,
            CommitAuthorResolver commitAuthorResolver,
            LabelRepository labelRepository,
            MilestoneRepository milestoneRepository,
            ProviderUserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ScmWorkItemIndex index,
            ApplicationEventPublisher eventPublisher,
            TeamRepository teamRepository) {
        super(userRepository, labelRepository, milestoneRepository, gitHubUserProcessor);
        this.teamRepository = teamRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.writer = writer;
        this.issueRepository = issueRepository;
        this.commitRepository = commitRepository;
        this.commitAuthorResolver = commitAuthorResolver;
        this.index = index;
        this.eventPublisher = eventPublisher;
    }

    /**
     * Process a GitHub pull request DTO and persist it as a PullRequest entity.
     * Publishes appropriate domain events based on what changed.
     * <p>
     * Uses atomic upsert to prevent race conditions when concurrent threads
     * (e.g., multiple inbox consumers or webhook handlers) process the same PR.
     * <p>
     * Uses (repository_id, issue_type, number) as the canonical uniqueness constraint.
     * Lookup is by (repository_id, number) via the PullRequest typed query.
     *
     * @return the processed PullRequest, or null if the repository context is missing
     */
    @Transactional
    @Nullable
    public PullRequest process(GitHubPullRequestDTO dto, ProcessingContext context) {
        return storeAndReport(dto, Set.of(), context);
    }

    @Transactional
    public @Nullable PullRequest processEdited(
            GitHubPullRequestDTO dto, Set<String> fields, ProcessingContext context) {
        return storeAndReport(dto, fields, context);
    }

    private @Nullable PullRequest storeAndReport(
            GitHubPullRequestDTO dto, Set<String> fields, ProcessingContext context) {
        PullRequest pr = processInternal(dto, null, context, Set.of(), false);
        if (pr != null
                && (context.isSync() || "edited".equals(context.webhookAction()))
                && pr.getDeletedAt() == null
                && dto.updatedAt() != null
                && dto.updatedAt().equals(pr.getUpdatedAt())
                && Objects.equals(dto.title(), pr.getTitle())
                && Objects.equals(dto.body(), pr.getBody())
                && dto.head() != null
                && Objects.equals(dto.head().sha(), pr.getHeadRefOid())) {
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestUpdated(GitHubPayloads.pullRequestData(pr), fields, context.event()));
        }
        return pr;
    }

    /**
     * Processes a read that only looks for facts Hephaestus lacks, of a pull request that did not change. A fact that it
     * learns at the stored version is stored, and is no occasion for a review: the work can be old. A change of a known
     * fact, such as a second push of one second, and a newer version are processed as in {@link #process}.
     */
    @Transactional
    @Nullable
    public PullRequest processFill(GitHubPullRequestDTO dto, ProcessingContext context) {
        return processInternal(dto, null, context, Set.of(), true);
    }

    /**
     * Internal method that handles pull request processing.
     *
     * @param named the events of the action that the webhook names. The caller publishes them, so this method leaves
     *              them out of what it finds.
     * @param fill whether the read is one of {@link #processFill}
     */
    @Nullable
    private PullRequest processInternal(
            GitHubPullRequestDTO dto,
            @Nullable String before,
            ProcessingContext context,
            Set<Class<? extends ScmDomainEvent.PullRequestEvent>> named,
            boolean fill) {
        Repository repository = context.repository();
        if (repository == null || repository.getId() == null) {
            log.warn("Skipped pull request processing: reason=missingRepository, prNumber={}", dto.number());
            return null;
        }

        // Check for valid native ID - required for provider-scoped upsert
        Long dbId = dto.getDatabaseId();
        if (dbId == null) {
            log.warn("Skipped pull request processing: reason=missingDatabaseId, prNumber={}", dto.number());
            return null;
        }

        Long serverId = Objects.requireNonNull(context.serverId(), "Pull request processing requires a provider");
        if (!serverId.equals(repository.getServerId())) return null;
        // Check if this is an update (for event publishing purposes)
        Optional<PullRequest> existingOpt =
                pullRequestRepository.findForUpdateByRepositoryIdAndNumber(repository.getId(), dto.number());
        boolean isNew = existingOpt.isEmpty();
        boolean fillsStoredVersion = fill
                && existingOpt
                        .map(PullRequest::getUpdatedAt)
                        .filter(stored -> stored.equals(dto.updatedAt()))
                        .isPresent();

        boolean opening = "opened".equals(context.webhookAction());
        PullRequestBefore known = existingOpt.map(PullRequestBefore::of).orElse(null);

        // Skip the core upsert if existing data is as new (prevents stale webhooks from
        // overwriting). A sync read that began after the stored write replaces it also at the same version: a review
        // event can store the version first, with less than the sync reads.
        // The facts only the GraphQL sync carries still land: a webhook stored GitHub's updated_at
        // first, and the sync row that follows carries the same moment with more in it. So do
        // review
        // requests received within the same second (sync-lifecycle.mdx § Reviewer lists are dated
        // snapshots).
        if (!isNew) {
            PullRequest existing = existingOpt.get();
            // A comment dates its text so an older review cannot supply branches. Only a full opening
            // can replace that entire stub under this lock, including the date checked by the upsert.
            if (opening
                    && existing.getState() == GitHubWork.State.OPEN
                    && existing.getDeletedAt() == null
                    && existing.getHeadRefOid() == null
                    && existing.getHeadRefName() == null
                    && existing.getBaseRefName() == null
                    && !existing.countsKnown()
                    && dto.updatedAt() != null
                    && dto.head() != null
                    && dto.head().sha() != null) {
                existing.setUpdatedAt(null);
            }
            // Provider dates have second precision: a push in the same second as the stored change is new work when it
            // continues from the stored head. Any other push in that second is older, and never moves the head back.
            boolean sameSecondPush = "synchronize".equals(context.webhookAction())
                    && before != null
                    && before.equals(existing.getHeadRefOid())
                    && dto.updatedAt() != null
                    && dto.updatedAt().equals(existing.getUpdatedAt());
            if (!sameSecondPush
                    && ProviderStateVersion.refuses(
                            dto.updatedAt(),
                            existing.getUpdatedAt(),
                            context.isSync(),
                            context.observedAt(),
                            existing.getLastSyncAt())) {
                log.debug(
                        "Skipped stale PR update: prId={}, existingUpdatedAt={}, dtoUpdatedAt={}",
                        existing.getId(),
                        existing.getUpdatedAt(),
                        dto.updatedAt());
                // GitHub's id of the pull request does not age: an older payload still carries it.
                boolean identityChanged = existing.identify(dbId, dto.nodeId());
                boolean sameVersion = !ProviderStateVersion.isOlder(dto.updatedAt(), existing.getUpdatedAt());
                boolean changed = sameVersion && updateReviewRequests(dto, existing, serverId, context.observedAt());
                changed |= sameVersion && applySyncOnlyFacts(dto, existing);
                boolean closingIssuesChanged = sameVersion && replaceClosingIssues(dto, existing, repository, context);
                PullRequest stored = changed || identityChanged || closingIssuesChanged
                        ? pullRequestRepository.save(existing)
                        : existing;
                if (closingIssuesChanged) {
                    eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                            GitHubPayloads.pullRequestData(stored),
                            fillsStoredVersion
                                    ? Set.of("relationships")
                                    : Set.of("relationships", ScmItemEvents.CLOSING_ISSUES_FIELD),
                            context.event()));
                }
                if (opening) offerOpening(stored, context);
                return stored;
            }
        }

        ProviderUser author = dto.author() != null ? findOrCreateAuthor(dto.author(), serverId) : null;
        ProviderUser mergedBy = dto.mergedBy() != null ? findOrCreateUser(dto.mergedBy(), serverId) : null;
        Milestone milestone = dto.milestone() != null ? findOrCreateMilestone(dto.milestone(), repository) : null;

        // Extract branch info
        String headRefName = dto.head() != null ? dto.head().ref() : null;
        String headRefOid = dto.head() != null ? dto.head().sha() : null;
        String baseRefName = dto.base() != null ? dto.base().ref() : null;
        String baseRefOid = dto.base() != null ? dto.base().sha() : null;

        // An earlier release stored an empty description as an empty text. It stays: with null, the unchanged work
        // would get another ScmVersion, and its results would no longer be current.
        String body = dto.body() == null
                        && existingOpt
                                .map(PullRequest::getBody)
                                .filter(String::isEmpty)
                                .isPresent()
                ? ""
                : dto.body();
        Instant now = Instant.now();
        var change = new PullRequestWriter.Snapshot(
                new PullRequestWriter.Identity(repository, dbId, dto.number()),
                dto.title(),
                body,
                convertState(dto.state()),
                dto.htmlUrl(),
                dto.locked(),
                dto.createdAt(),
                dto.updatedAt(),
                dto.closedAt(),
                author != null ? author.getId() : null,
                milestone != null ? milestone.getId() : null,
                dto.isDraft(),
                new PullRequestWriter.Merge(
                        dto.isMerged(),
                        dto.mergedAt(),
                        mergedBy != null ? mergedBy.getId() : null,
                        dto.isMerged()
                                        && dto.mergeCommitSha() != null
                                        && dto.mergeCommitSha().matches("[0-9a-f]{40}")
                                ? dto.mergeCommitSha()
                                : null),
                new PullRequestWriter.Revision(headRefName, baseRefName, headRefOid, baseRefOid),
                new PullRequestWriter.Counts(
                        dto.commentsCount(), dto.commits(), dto.additions(), dto.deletions(), dto.changedFiles()),
                new PullRequestWriter.Readiness(dto.reviewDecision(), dto.mergeStateStatus(), dto.isMergeable()),
                now);
        var result = writer.write(change);
        PullRequest pr = result.stored();

        // A write that the stored version refused did not bring the id to a row that a comment stored.
        boolean identityChanged = pr.identify(dbId, dto.nodeId());
        if (!result.applied()) {
            if (identityChanged) pr = pullRequestRepository.save(pr);
            if (opening) offerOpening(pr, context);
            return pr;
        }

        boolean closingIssuesChanged = replaceClosingIssues(dto, pr, repository, context);
        // Handle ManyToMany relationships (labels, assignees, requestedReviewers)
        boolean relationshipsChanged =
                updateRelationships(dto, pr, repository, serverId, context.observedAt()) || closingIssuesChanged;

        // Save identity and relationship changes; only relationships are a change of the work.
        if (identityChanged || relationshipsChanged) {
            pr = pullRequestRepository.save(pr);
        }

        // Upsert merge commit if present (from GraphQL data — zero extra rate limit cost)
        upsertMergeCommit(dto, repository, context);

        // Publish events
        if (known == null) {
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestCreated(GitHubPayloads.pullRequestData(pr), context.event()));
            log.debug("Created pull request: prId={}, prNumber={}", pr.getId(), dto.number());

            // Emit lifecycle events for PRs that arrived already in a terminal state during sync.
            // Skipped when called from processClosed() which emits its own events.
            if (!named.contains(ScmDomainEvent.PullRequestClosed.class)
                    && (pr.getState() == GitHubWork.State.CLOSED || pr.getState() == GitHubWork.State.MERGED)) {
                ScmEventPayload.PullRequestData prData = GitHubPayloads.pullRequestData(pr);
                EventContext eventContext = context.event();
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestClosed(prData, pr.isMerged(), eventContext));
                if (pr.isMerged()) {
                    eventPublisher.publishEvent(new ScmDomainEvent.PullRequestMerged(prData, eventContext));
                }
                log.debug(
                        "Emitted lifecycle events for already-terminal PR: prId={}, merged={}",
                        pr.getId(),
                        pr.isMerged());
            }
        } else if (opening) {
            offerOpening(pr, context);
        } else {
            Set<String> changedFields =
                    context.isSync() ? computeChangedFields(existingOpt.get(), pr) : new HashSet<>();
            if (!changedFields.isEmpty() || relationshipsChanged) {
                if (relationshipsChanged) {
                    changedFields.add("relationships");
                }
                if (closingIssuesChanged) {
                    changedFields.add(ScmItemEvents.CLOSING_ISSUES_FIELD);
                }
                // The event still settles an occasion that waits for the base. Without these fields it records none.
                if (fillsStoredVersion) changedFields.removeAll(ScmItemEvents.LINKED_PULL_REQUEST_MATERIAL_FIELDS);
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                        GitHubPayloads.pullRequestData(pr), changedFields, context.event()));
                log.debug("Updated pull request: prId={}, changedFields={}", pr.getId(), changedFields);
            }
            // A webhook can be the first to show a change whose own webhook is lost. The next sync then finds no
            // difference, so the change is recorded here.
            known.eventsUntil(pr, context.event().withoutReport()).stream()
                    .filter(event -> !named.contains(event.getClass()))
                    .forEach(eventPublisher::publishEvent);
        }

        return pr;
    }

    private void offerOpening(PullRequest pr, ProcessingContext context) {
        if (pr.getState() != GitHubWork.State.OPEN || pr.getDeletedAt() != null) return;
        eventPublisher.publishEvent(new ScmDomainEvent.PullRequestCreated(
                GitHubPayloads.pullRequestData(pr), context.event().withoutReport()));
    }

    /**
     * Processes a payload and publishes its lifecycle event under the event's own identity. A first delivery that
     * arrives after a later change still records its occasion for the current work, if no earlier write reported it; a
     * redelivery of the same event records none (sync-lifecycle.mdx § A redelivered or older payload changes nothing).
     */
    @Nullable
    private PullRequest processLifecycle(
            GitHubPullRequestDTO dto,
            ProcessingContext context,
            Set<Class<? extends ScmDomainEvent.PullRequestEvent>> named,
            BiConsumer<PullRequest, EventContext> publish) {
        return processLifecycle(dto, null, context, named, publish);
    }

    @Nullable
    private PullRequest processLifecycle(
            GitHubPullRequestDTO dto,
            @Nullable String before,
            ProcessingContext context,
            Set<Class<? extends ScmDomainEvent.PullRequestEvent>> named,
            BiConsumer<PullRequest, EventContext> publish) {
        PullRequest pr = processInternal(dto, before, context, named, false);
        if (pr != null) {
            publish.accept(pr, context.event().withSourceKey(sourceKey(pr.getId(), dto, before, context)));
        }
        return pr;
    }

    /**
     * The identity of the action this payload reports. A close or a merge needs none: its stored moment identifies it
     * ({@link ScmEventIdentity#of}). A label change records no occasion.
     */
    private static @Nullable String sourceKey(
            long pullRequestId, GitHubPullRequestDTO dto, @Nullable String before, ProcessingContext context) {
        return switch (Objects.requireNonNullElse(context.webhookAction(), "")) {
            case "synchronize" ->
                dto.head() == null || dto.head().sha() == null
                        ? null
                        : ScmEventIdentity.push(
                                pullRequestId,
                                before != null ? before : Objects.toString(dto.updatedAt(), null),
                                dto.head().sha());
            case "ready_for_review" -> ScmEventIdentity.transition(pullRequestId, "ready", dto.updatedAt());
            case "converted_to_draft" -> ScmEventIdentity.transition(pullRequestId, "draft", dto.updatedAt());
            case "reopened" -> ScmEventIdentity.transition(pullRequestId, "reopened", dto.updatedAt());
            default -> null;
        };
    }

    /**
     * Updates ManyToMany relationships that can't be handled by the atomic upsert.
     *
     * @return true if any relationships were changed
     */
    private boolean updateRelationships(
            GitHubPullRequestDTO dto, PullRequest pr, Repository repository, Long serverId, Instant observedAt) {
        boolean assigneesChanged =
                updateAssignees(Objects.requireNonNullElse(dto.assignees(), List.of()), pr.getAssignees(), serverId);
        boolean labelsChanged =
                updateLabels(Objects.requireNonNullElse(dto.labels(), List.of()), pr.getLabels(), repository);
        boolean reviewRequestsChanged = updateReviewRequests(dto, pr, serverId, observedAt);
        boolean syncOnlyFactsChanged = applySyncOnlyFacts(dto, pr);
        return assigneesChanged || labelsChanged || reviewRequestsChanged || syncOnlyFactsChanged;
    }

    /** The people and teams the payload asks for a review, received at {@code observedAt}. */
    private boolean updateReviewRequests(GitHubPullRequestDTO dto, PullRequest pr, Long serverId, Instant observedAt) {
        boolean reviewersChanged = updateRequestedReviewers(dto.requestedReviewers(), pr, serverId, observedAt);
        boolean teamsChanged = dto.requestedTeamIds() != null
                && pr.replaceRequestedTeams(requestedTeams(dto.requestedTeamIds(), serverId), observedAt);
        return reviewersChanged || teamsChanged;
    }

    /** The requested teams Hephaestus has synced; a team it does not know is left out. */
    private Set<Team> requestedTeams(List<Long> nativeIds, Long serverId) {
        return nativeIds.isEmpty()
                ? Set.of()
                : new HashSet<>(teamRepository.findAllByNativeIdInAndServerId(nativeIds, serverId));
    }

    /**
     * The other facts only the GraphQL sync reads — the head's check rollup, the review decision and the
     * merge state. A webhook payload carries none of them (null) and leaves the record as it is; a sync
     * row carries them whether or not the core row moved.
     *
     * @return whether anything changed
     */
    private boolean applySyncOnlyFacts(GitHubPullRequestDTO dto, PullRequest pr) {
        boolean changed = false;
        if (dto.headChecks() != null) {
            changed |= pr.observeHeadChecks(
                    dto.headChecks().sha(), dto.headChecks().state(), true);
        }
        if (dto.reviewDecision() != null && dto.reviewDecision() != pr.getReviewDecision()) {
            pr.setReviewDecision(dto.reviewDecision());
            changed = true;
        }
        if (dto.mergeStateStatus() != null && dto.mergeStateStatus() != pr.getMergeStateStatus()) {
            pr.setMergeStateStatus(dto.mergeStateStatus());
            changed = true;
        }
        if (dto.isMergeable() != null && !dto.isMergeable().equals(pr.getMergeable())) {
            pr.setMergeable(dto.isMergeable());
            changed = true;
        }
        return changed;
    }

    /** Only the GraphQL sync reads what a pull request closes; a webhook payload carries none and keeps the record. */
    private boolean replaceClosingIssues(
            GitHubPullRequestDTO dto, PullRequest pr, Repository repository, ProcessingContext context) {
        return context.isSync()
                && dto.closingIssueNumbers() != null
                && context.scopeId() != null
                && pr.getUpdatedAt() != null
                && index.closes(
                        context.scopeId(),
                        repository.getId(),
                        pr.getId(),
                        pr.getUpdatedAt(),
                        "closingIssuesReferences",
                        resolveLocalIssues(repository, dto.closingIssueNumbers()).stream()
                                .map(Issue::getId)
                                .toList());
    }

    private Set<Issue> resolveLocalIssues(Repository repository, List<Integer> numbers) {
        Set<Issue> issues = new HashSet<>();
        for (Integer number : numbers) {
            issueRepository
                    .findByRepositoryIdAndNumber(repository.getId(), number)
                    .ifPresent(issues::add);
        }
        return issues;
    }

    /**
     * Computes which scalar fields changed between the old and new PR state.
     * Relationship changes (labels, assignees, reviewers) are tracked separately.
     */
    private Set<String> computeChangedFields(PullRequest oldPr, PullRequest newPr) {
        Set<String> changedFields = new HashSet<>();

        if (!Objects.equals(oldPr.getTitle(), newPr.getTitle())) {
            changedFields.add("title");
        }
        if (!Objects.equals(oldPr.getBody(), newPr.getBody())) {
            changedFields.add("body");
        }
        if (oldPr.getState() != newPr.getState()) {
            changedFields.add("state");
        }
        if (oldPr.isDraft() != newPr.isDraft()) {
            changedFields.add("draft");
        }
        if (oldPr.isMerged() != newPr.isMerged()) {
            changedFields.add("merged");
        }
        if (!Objects.equals(oldPr.getMergedAt(), newPr.getMergedAt())) {
            changedFields.add("mergedAt");
        }
        if (oldPr.getAdditions() != newPr.getAdditions()) {
            changedFields.add("additions");
        }
        if (oldPr.getDeletions() != newPr.getDeletions()) {
            changedFields.add("deletions");
        }
        if (oldPr.getCommits() != newPr.getCommits()) {
            changedFields.add("commits");
        }
        // A comment or a review can store the pull request first, without its counts. The first payload that has them
        // reports the head as new, also if a review already named it: only now is the work whole. A sync that fills in
        // a pull request at its stored version found no new work, and it can be old: no practice reviews it for that.
        boolean headMoved = !Objects.equals(oldPr.getHeadRefOid(), newPr.getHeadRefOid());
        boolean filledIn = Objects.equals(oldPr.getUpdatedAt(), newPr.getUpdatedAt());
        if (filledIn
                ? headMoved && oldPr.getHeadRefOid() != null
                : headMoved || (!oldPr.countsKnown() && newPr.countsKnown())) {
            changedFields.add("headRefOid");
        }

        return changedFields;
    }

    /**
     * Process a closed event.
     */
    @Transactional
    @Nullable
    public PullRequest processClosed(GitHubPullRequestDTO dto, ProcessingContext context) {
        return processLifecycle(dto, context, CLOSED, (pr, eventContext) -> {
            if (pr.getState() == GitHubWork.State.OPEN) {
                return;
            }
            boolean wasMerged = dto.isMerged();
            ScmEventPayload.PullRequestData prData = GitHubPayloads.pullRequestData(pr);

            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestClosed(prData, wasMerged, eventContext));

            if (wasMerged) {
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestMerged(prData, eventContext));
                log.info("Merged pull request: prId={}, prNumber={}", pr.getId(), pr.getNumber());
            } else {
                log.debug("Closed pull request: prId={}, merged=false", pr.getId());
            }
        });
    }

    /**
     * Process a reopened event.
     */
    @Transactional
    @Nullable
    public PullRequest processReopened(GitHubPullRequestDTO dto, ProcessingContext context) {
        return processLifecycle(dto, context, Set.of(ScmDomainEvent.PullRequestReopened.class), (pr, eventContext) -> {
            if (pr.getState() != GitHubWork.State.OPEN) {
                return;
            }
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestReopened(GitHubPayloads.pullRequestData(pr), eventContext));
            log.debug("Reopened pull request: prId={}", pr.getId());
        });
    }

    /**
     * Process a ready_for_review event.
     */
    @Transactional
    @Nullable
    public PullRequest processReadyForReview(GitHubPullRequestDTO dto, ProcessingContext context) {
        return processLifecycle(dto, context, Set.of(ScmDomainEvent.PullRequestReady.class), (pr, eventContext) -> {
            if (pr.isDraft()) {
                return;
            }
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestReady(GitHubPayloads.pullRequestData(pr), eventContext));
            log.debug("Marked pull request ready for review: prId={}", pr.getId());
        });
    }

    /**
     * Process a converted_to_draft event.
     */
    @Transactional
    @Nullable
    public PullRequest processConvertedToDraft(GitHubPullRequestDTO dto, ProcessingContext context) {
        return processLifecycle(dto, context, Set.of(ScmDomainEvent.PullRequestDrafted.class), (pr, eventContext) -> {
            if (!pr.isDraft()) {
                return;
            }
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestDrafted(GitHubPayloads.pullRequestData(pr), eventContext));
            log.debug("Converted pull request to draft: prId={}", pr.getId());
        });
    }

    /**
     * Process a synchronize event (new commits pushed).
     */
    @Transactional
    @Nullable
    public PullRequest processSynchronize(
            GitHubPullRequestDTO dto, @Nullable String before, ProcessingContext context) {
        return processLifecycle(
                dto, before, context, Set.of(ScmDomainEvent.PullRequestSynchronized.class), (pr, eventContext) -> {
                    if (dto.head() == null || !Objects.equals(dto.head().sha(), pr.getHeadRefOid())) return;
                    eventPublisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(
                            GitHubPayloads.pullRequestData(pr), eventContext));
                    log.debug("Synchronized pull request: prId={}", pr.getId());
                });
    }

    /**
     * Process a labeled event.
     */
    @Transactional
    @Nullable
    public PullRequest processLabeled(GitHubPullRequestDTO dto, GitHubLabelDTO labelDto, ProcessingContext context) {
        return processLifecycle(dto, context, Set.of(), (pr, eventContext) -> {
            Label label = findOrCreateLabel(
                    labelDto, Objects.requireNonNull(context.repository(), "Label event requires a repository"));
            if (label != null) {
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestLabeled(
                        GitHubPayloads.pullRequestData(pr), GitHubPayloads.labelData(label), eventContext));
                log.debug("Labeled pull request: prId={}, labelName={}", pr.getId(), label.getName());
            }
        });
    }

    /**
     * Process an unlabeled event.
     */
    @Transactional
    @Nullable
    public PullRequest processUnlabeled(GitHubPullRequestDTO dto, GitHubLabelDTO labelDto, ProcessingContext context) {
        return processLifecycle(dto, context, Set.of(), (pr, eventContext) -> {
            Label label = findOrCreateLabel(
                    labelDto, Objects.requireNonNull(context.repository(), "Label event requires a repository"));
            if (label != null) {
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUnlabeled(
                        GitHubPayloads.pullRequestData(pr), GitHubPayloads.labelData(label), eventContext));
                log.debug("Unlabeled pull request: prId={}, labelName={}", pr.getId(), label.getName());
            }
        });
    }

    static GitHubWork.State convertState(@Nullable String state) {
        if (state == null) {
            log.warn(
                    "PR state is null, defaulting to OPEN. This may indicate missing data in webhook or GraphQL response.");
            return GitHubWork.State.OPEN;
        }
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "OPEN" -> GitHubWork.State.OPEN;
            case "CLOSED" -> GitHubWork.State.CLOSED;
            case "MERGED" -> GitHubWork.State.MERGED;
            default -> {
                log.warn("Unknown PR state '{}', defaulting to OPEN", state);
                yield GitHubWork.State.OPEN;
            }
        };
    }

    /**
     * Upserts the merge commit when GraphQL data provides full merge commit metadata.
     * This piggybacks on data already fetched in the PR query (flat fields on Commit type)
     * so it costs zero additional rate limit points.
     * <p>
     * After upserting the commit, links it to the PR in the {@code github.pull_request_commit}
     * so that the association is established immediately (not deferred to enrichment).
     */
    private void upsertMergeCommit(GitHubPullRequestDTO dto, Repository repository, ProcessingContext context) {
        var info = dto.mergeCommitInfo();
        if (info == null || info.sha() == null) {
            return;
        }

        boolean isNew = !commitRepository.existsByShaAndRepositoryId(info.sha(), repository.getId());

        Long serverId = repository.getServerId();
        Long authorId = commitAuthorResolver.resolveByLogin(info.authorLogin(), serverId);
        Long committerId = commitAuthorResolver.resolveByLogin(info.committerLogin(), serverId);

        String htmlUrl = "https://github.com/" + repository.getNameWithOwner() + "/commit/" + info.sha();

        var observation = new CommitObservation(
                repository.getId(),
                info.sha(),
                info.message(),
                info.messageBody(),
                htmlUrl,
                info.authoredDate(),
                info.committedDate(),
                new CommitObservation.Actor(authorId, info.authorEmail()),
                new CommitObservation.Actor(committerId, info.committerEmail()));
        observation.storeProviderCommit(commitRepository, info.additions(), info.deletions(), info.changedFiles());

        var commitOpt = commitRepository.findByShaAndRepositoryId(info.sha(), repository.getId());
        if (commitOpt.isPresent()) {
            pullRequestRepository.linkCommit(commitOpt.get().getId(), repository.getId(), List.of(dto.number()));
        }

        if (isNew && commitOpt.isPresent()) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommitCreated(
                    ScmEventPayload.CommitData.from(commitOpt.get()), context.event()));
        }

        log.debug(
                "Upserted merge commit: sha={}, repository={}, isNew={}",
                info.sha(),
                repository.getNameWithOwner(),
                isNew);
    }
}
