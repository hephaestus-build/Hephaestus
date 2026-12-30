package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest;

import de.tum.cit.aet.hephaestus.work.integrations.github.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubMisfiledWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestBefore;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestWriter;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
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
    private final ApplicationEventPublisher eventPublisher;
    private final TeamRepository teamRepository;
    private final GitHubMisfiledWork misfiledWork;

    public GitHubPullRequestProcessor(
            PullRequestRepository pullRequestRepository,
            PullRequestWriter writer,
            IssueRepository issueRepository,
            CommitRepository commitRepository,
            CommitAuthorResolver commitAuthorResolver,
            LabelRepository labelRepository,
            MilestoneRepository milestoneRepository,
            UserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher,
            TeamRepository teamRepository,
            GitHubMisfiledWork misfiledWork) {
        super(userRepository, labelRepository, milestoneRepository, gitHubUserProcessor);
        this.teamRepository = teamRepository;
        this.misfiledWork = misfiledWork;
        this.pullRequestRepository = pullRequestRepository;
        this.writer = writer;
        this.issueRepository = issueRepository;
        this.commitRepository = commitRepository;
        this.commitAuthorResolver = commitAuthorResolver;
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
        return processInternal(dto, null, context, Set.of(), false);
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

        Long providerId = Objects.requireNonNull(context.providerId(), "Pull request processing requires a provider");
        if (!providerId.equals(repository.getProviderId())) return null;
        var relocation = misfiledWork.relocate(
                repository, providerId, dbId, dto.number(), "PULL_REQUEST", ScmItemEvents.PULL_REQUEST);
        if (relocation == GitHubMisfiledWork.Outcome.SKIPPED) return null;
        boolean moved = relocation == GitHubMisfiledWork.Outcome.MOVED;

        // Check if this is an update (for event publishing purposes)
        Optional<PullRequest> existingOpt =
                pullRequestRepository.findForUpdateByRepositoryIdAndNumber(repository.getId(), dto.number());
        boolean isNew = existingOpt.isEmpty();
        boolean fillsStoredVersion = fill
                && existingOpt
                        .map(PullRequest::getUpdatedAt)
                        .filter(stored -> stored.equals(dto.updatedAt()))
                        .isPresent();

        // Detect issue_type mismatch: entity exists as ISSUE but we're processing it as a PR.
        // This happens when a comment webhook creates a stub ISSUE before the PR webhook arrives.
        // Must correct the discriminator BEFORE the upsert, because ON CONFLICT matches on
        // (repository_id, issue_type, number) — a mismatched issue_type would cause an INSERT
        // instead of an UPDATE, violating the (provider_id, native_id) constraint.
        boolean promotedFromIssue = false;
        if (isNew) {
            Optional<Issue> existingIssue =
                    issueRepository.findByRepositoryIdAndNumber(repository.getId(), dto.number());
            if (existingIssue.isPresent()) {
                issueRepository.correctDiscriminator(repository.getId(), dto.number(), "ISSUE", "PULL_REQUEST");
                promotedFromIssue = true;
                isNew = false;
                log.info(
                        "Corrected issue_type from ISSUE to PULL_REQUEST: repositoryId={}, number={}",
                        repository.getId(),
                        dto.number());
            }
        }

        boolean opening = "opened".equals(context.webhookAction());
        PullRequestBefore known = existingOpt.map(PullRequestBefore::of).orElse(null);

        // Skip the core upsert if existing data is as new (prevents stale webhooks from
        // overwriting). A sync read that began after the stored write replaces it also at the same version: a review
        // event can store the version first, with less than the sync reads.
        // Skip stale check for promotions and moves — the entity needs all PR fields populated by the upsert.
        // The facts only the GraphQL sync carries still land: a webhook stored GitHub's updated_at
        // first, and the sync row that follows carries the same moment with more in it. So do
        // review
        // requests received within the same second (sync-lifecycle.mdx § Reviewer lists are dated
        // snapshots).
        if (!isNew && !promotedFromIssue && !moved) {
            PullRequest existing = existingOpt.get();
            // A comment dates its text so an older review cannot supply branches. Only a full opening
            // can replace that entire stub under this lock, including the date checked by the upsert.
            if (opening
                    && existing.getState() == Issue.State.OPEN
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
                // The provider's id for the pull request does not age: an older payload still
                // carries it.
                boolean identityChanged = adoptCanonicalNativeId(existing, dbId, providerId);
                boolean sameVersion = !ProviderStateVersion.isOlder(dto.updatedAt(), existing.getUpdatedAt());
                boolean changed = sameVersion && updateReviewRequests(dto, existing, providerId, context.observedAt());
                changed |= sameVersion && applySyncOnlyFacts(dto, existing);
                boolean closingIssuesChanged = sameVersion && replaceClosingIssues(dto, existing, repository, context);
                PullRequest stored = changed || identityChanged || closingIssuesChanged
                        ? pullRequestRepository.save(existing)
                        : existing;
                if (closingIssuesChanged) {
                    eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                            ScmEventPayload.PullRequestData.from(stored),
                            fillsStoredVersion
                                    ? Set.of("relationships")
                                    : Set.of("relationships", ScmItemEvents.CLOSING_ISSUES_FIELD),
                            EventContext.from(context)));
                }
                if (opening) offerOpening(stored, context);
                return stored;
            }
        }

        User author = dto.author() != null ? findOrCreateAuthor(dto.author(), providerId) : null;
        User mergedBy = dto.mergedBy() != null ? findOrCreateUser(dto.mergedBy(), providerId) : null;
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
                dto.state(),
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
        var result = writer.writeStableNumber(change);
        PullRequest pr = result.stored();

        // The upsert keeps the selected row's native id on a natural-key conflict: a promoted
        // issue, a
        // stale row, or a comment stub inserted after the lookup above. This row is the one it
        // locked.
        boolean identityChanged = adoptCanonicalNativeId(pr, dbId, providerId);
        if (!result.applied()) {
            if (identityChanged) pr = pullRequestRepository.save(pr);
            if (opening) offerOpening(pr, context);
            return pr;
        }

        boolean closingIssuesChanged = replaceClosingIssues(dto, pr, repository, context);
        // Handle ManyToMany relationships (labels, assignees, requestedReviewers)
        boolean relationshipsChanged =
                updateRelationships(dto, pr, repository, providerId, context.observedAt()) || closingIssuesChanged;

        // Save identity and relationship changes; only relationships are a change of the work.
        if (identityChanged || relationshipsChanged) {
            pr = pullRequestRepository.save(pr);
        }

        // Upsert merge commit if present (from GraphQL data — zero extra rate limit cost)
        upsertMergeCommit(dto, repository, context);

        // Publish events
        // Promotions (ISSUE→PR) are treated as new for event purposes: existingOpt is empty
        // because the entity was an Issue, not a PullRequest, so computeChangedFields would crash.
        if (known == null) {
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestCreated(
                    ScmEventPayload.PullRequestData.from(pr), EventContext.from(context)));
            log.debug("Created pull request: prId={}, prNumber={}", pr.getId(), dto.number());

            // Emit lifecycle events for PRs that arrived already in a terminal state during sync.
            // Skipped when called from processClosed() which emits its own events.
            if (!named.contains(ScmDomainEvent.PullRequestClosed.class)
                    && (pr.getState() == Issue.State.CLOSED || pr.getState() == Issue.State.MERGED)) {
                ScmEventPayload.PullRequestData prData = ScmEventPayload.PullRequestData.from(pr);
                EventContext eventContext = EventContext.from(context);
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
            Set<String> changedFields = computeChangedFields(existingOpt.get(), pr, context.isSync());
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
                        ScmEventPayload.PullRequestData.from(pr), changedFields, EventContext.from(context)));
                log.debug("Updated pull request: prId={}, changedFields={}", pr.getId(), changedFields);
            }
            // A webhook can be the first to show a change whose own webhook is lost. The next sync then finds no
            // difference, so the change is recorded here.
            known.eventsUntil(pr, EventContext.from(context).withoutReport()).stream()
                    .filter(event -> !named.contains(event.getClass()))
                    .forEach(eventPublisher::publishEvent);
        }

        return pr;
    }

    private void offerOpening(PullRequest pr, ProcessingContext context) {
        if (pr.getState() != Issue.State.OPEN || pr.getDeletedAt() != null) return;
        eventPublisher.publishEvent(new ScmDomainEvent.PullRequestCreated(
                ScmEventPayload.PullRequestData.from(pr),
                EventContext.from(context).withoutReport()));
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
            publish.accept(pr, EventContext.from(context).withSourceKey(sourceKey(pr.getId(), dto, before, context)));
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
     * Full PR payloads carry the canonical PR id; comment stubs carry a different issue-resource id.
     * The existing provider-native-id constraint refuses collisions without merging internal rows.
     */
    private static boolean adoptCanonicalNativeId(PullRequest pr, long canonicalId, Long providerId) {
        if (!providerId.equals(pr.getProviderId())) {
            throw new IllegalStateException("Pull request belongs to another provider: prId=" + pr.getId());
        }
        if (Objects.equals(pr.getNativeId(), canonicalId)) {
            return false;
        }
        pr.setNativeId(canonicalId);
        return true;
    }

    /**
     * Updates ManyToMany relationships that can't be handled by the atomic upsert.
     *
     * @return true if any relationships were changed
     */
    private boolean updateRelationships(
            GitHubPullRequestDTO dto, PullRequest pr, Repository repository, Long providerId, Instant observedAt) {
        boolean assigneesChanged =
                updateAssignees(Objects.requireNonNullElse(dto.assignees(), List.of()), pr.getAssignees(), providerId);
        boolean labelsChanged =
                updateLabels(Objects.requireNonNullElse(dto.labels(), List.of()), pr.getLabels(), repository);
        boolean reviewRequestsChanged = updateReviewRequests(dto, pr, providerId, observedAt);
        boolean syncOnlyFactsChanged = applySyncOnlyFacts(dto, pr);
        return assigneesChanged || labelsChanged || reviewRequestsChanged || syncOnlyFactsChanged;
    }

    /** The people and teams the payload asks for a review, received at {@code observedAt}. */
    private boolean updateReviewRequests(
            GitHubPullRequestDTO dto, PullRequest pr, Long providerId, Instant observedAt) {
        boolean reviewersChanged = updateRequestedReviewers(dto.requestedReviewers(), pr, providerId, observedAt);
        boolean teamsChanged = dto.requestedTeamIds() != null
                && pr.replaceRequestedTeams(requestedTeams(dto.requestedTeamIds(), providerId), observedAt);
        return reviewersChanged || teamsChanged;
    }

    /** The requested teams Hephaestus has synced; a team it does not know is left out. */
    private Set<Team> requestedTeams(List<Long> nativeIds, Long providerId) {
        return nativeIds.isEmpty()
                ? Set.of()
                : new HashSet<>(teamRepository.findAllByNativeIdInAndProviderId(nativeIds, providerId));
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
                && pr.replaceClosingIssues(resolveLocalIssues(repository, dto.closingIssueNumbers()));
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
    private Set<String> computeChangedFields(PullRequest oldPr, PullRequest newPr, boolean sync) {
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
        boolean filledIn = sync && Objects.equals(oldPr.getUpdatedAt(), newPr.getUpdatedAt());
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
            if (pr.getState() == Issue.State.OPEN) {
                return;
            }
            boolean wasMerged = dto.isMerged();
            ScmEventPayload.PullRequestData prData = ScmEventPayload.PullRequestData.from(pr);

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
            if (pr.getState() != Issue.State.OPEN) {
                return;
            }
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestReopened(ScmEventPayload.PullRequestData.from(pr), eventContext));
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
                    new ScmDomainEvent.PullRequestReady(ScmEventPayload.PullRequestData.from(pr), eventContext));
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
                    new ScmDomainEvent.PullRequestDrafted(ScmEventPayload.PullRequestData.from(pr), eventContext));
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
                    eventPublisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(
                            ScmEventPayload.PullRequestData.from(pr), eventContext));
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
                        ScmEventPayload.PullRequestData.from(pr), ScmEventPayload.LabelData.from(label), eventContext));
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
                        ScmEventPayload.PullRequestData.from(pr), ScmEventPayload.LabelData.from(label), eventContext));
                log.debug("Unlabeled pull request: prId={}, labelName={}", pr.getId(), label.getName());
            }
        });
    }

    private Issue.State convertState(@Nullable String state) {
        if (state == null) {
            log.warn(
                    "PR state is null, defaulting to OPEN. This may indicate missing data in webhook or GraphQL response.");
            return Issue.State.OPEN;
        }
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "OPEN" -> Issue.State.OPEN;
            case "CLOSED" -> Issue.State.CLOSED;
            case "MERGED" -> Issue.State.MERGED;
            default -> {
                log.warn("Unknown PR state '{}', defaulting to OPEN", state);
                yield Issue.State.OPEN;
            }
        };
    }

    /**
     * Upserts the merge commit when GraphQL data provides full merge commit metadata.
     * This piggybacks on data already fetched in the PR query (flat fields on Commit type)
     * so it costs zero additional rate limit points.
     * <p>
     * After upserting the commit, links it to the PR in the commit_pull_request join table
     * so that the association is established immediately (not deferred to enrichment).
     */
    private void upsertMergeCommit(GitHubPullRequestDTO dto, Repository repository, ProcessingContext context) {
        var info = dto.mergeCommitInfo();
        if (info == null || info.sha() == null) {
            return;
        }

        boolean isNew = !commitRepository.existsByShaAndRepositoryId(info.sha(), repository.getId());

        Long providerId = repository.getProviderId();
        Long authorId = commitAuthorResolver.resolveByLogin(info.authorLogin(), providerId);
        Long committerId = commitAuthorResolver.resolveByLogin(info.committerLogin(), providerId);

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
            commitRepository.linkCommitToPullRequests(
                    commitOpt.get().getId(), repository.getId(), List.of(dto.number()));
        }

        if (isNew && commitOpt.isPresent()) {
            eventPublisher.publishEvent(new ScmDomainEvent.CommitCreated(
                    ScmEventPayload.CommitData.from(commitOpt.get()), EventContext.from(context)));
        }

        log.debug(
                "Upserted merge commit: sha={}, repository={}, isNew={}",
                info.sha(),
                repository.getNameWithOwner(),
                isNew);
    }
}
