package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItemKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.deleteditem.DeletedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueWriter;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ListedItems;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.WorkActors;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitLab issues.
 * <p>
 * Handles conversion of GitLab issue data (from webhooks and GraphQL sync) to Issue entities.
 * Follows the same patterns as {@link de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor}.
 * <p>
 * Confidential issues are skipped entirely (not stored in the database).
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueProcessor.class);

    private final IssueRepository issueRepository;
    private final IssueWriter issueWriter;
    private final GitLabMilestoneProcessor milestones;
    private final IssueTypeRepository issueTypeRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final GitLabItemIdentity identity;
    private final DeletedItems deletedItems;
    private final WorkActors actors;

    public GitLabIssueProcessor(
            GitLabUserService gitLabUserService,
            IssueRepository issueRepository,
            IssueWriter issueWriter,
            GitLabMilestoneProcessor milestones,
            IssueTypeRepository issueTypeRepository,
            UserRepository userRepository,
            LabelRepository labelRepository,
            ApplicationEventPublisher eventPublisher,
            GitLabItemIdentity identity,
            DeletedItems deletedItems,
            WorkActors actors) {
        super(gitLabUserService, userRepository, labelRepository);
        this.issueRepository = issueRepository;
        this.issueWriter = issueWriter;
        this.milestones = milestones;
        this.issueTypeRepository = issueTypeRepository;
        this.eventPublisher = eventPublisher;
        this.identity = identity;
        this.deletedItems = deletedItems;
        this.actors = actors;
    }

    @Transactional
    @Nullable
    public Issue process(GitLabIssueEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        Issue issue = processed.issue();
        boolean opening =
                "open".equals(context.webhookAction()) && (processed.superseded() || processed.previous() != null);
        if (opening && issue.getState() == Issue.State.OPEN && issue.getDeletedAt() == null) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(
                    ScmEventPayload.IssueData.from(issue),
                    EventContext.from(context).withoutReport()));
        }
        return issue;
    }

    /**
     * What a webhook did to its issue.
     *
     * @param previous the issue as stored before this webhook, read under its lock; null when none was stored
     */
    private record Processed(Issue issue, boolean superseded, ScmEventPayload.@Nullable IssueData previous) {}

    /** Null when the webhook is skipped, or refused because its number holds another issue. */
    @Nullable
    private Processed processInternal(GitLabIssueEventDTO event, ProcessingContext context) {
        var attrs = event.objectAttributes();
        if (attrs == null || attrs.id() == null || attrs.iid() == null) {
            log.warn("Skipped issue event with missing object attributes or identifiers");
            return null;
        }
        if (event.isConfidential()) {
            log.debug("Skipped confidential issue: iid={}", attrs.iid());
            return null;
        }
        long repositoryId = Objects.requireNonNull(context.repository()).getId();
        if (deletedItems.contains(repositoryId, DeletedItemKind.ISSUE, attrs.id())) {
            log.debug("Skipped issue event: reason=deletedOnGitLab, iid={}", attrs.iid());
            return null;
        }
        // An older webhook would restore older work (sync-lifecycle.mdx). The row lock makes the compare and the write
        // after it one step.
        issueRepository.lockByRepositoryIdAndNumber(repositoryId, attrs.iid());
        Issue stored = issueRepository
                .findByRepositoryIdAndNumber(repositoryId, attrs.iid())
                .orElse(null);
        // Identity before version: a webhook about another issue is never compared with this one.
        if (stored != null
                && identity.refuses(
                        GitLabItemIdentity.Path.ISSUE_WEBHOOK,
                        repositoryId,
                        attrs.iid(),
                        stored.getNativeId(),
                        attrs.id())) {
            return null;
        }
        if (stored != null
                && stored.getDeletedAt() != null
                && !stored.isHiddenAsConfidential()
                && ListedItems.keepsHidden(stored.getDeletedAt(), parseGitLabTimestamp(attrs.updatedAt()))) {
            log.debug("Skipped webhook of a deleted issue: iid={}, eventUpdatedAt={}", attrs.iid(), attrs.updatedAt());
            return null;
        }
        if (stored != null
                && ProviderStateVersion.cannotReplace(parseGitLabTimestamp(attrs.updatedAt()), stored.getUpdatedAt())) {
            log.debug(
                    "Skipped stale issue webhook: iid={}, existingUpdatedAt={}, eventUpdatedAt={}",
                    attrs.iid(),
                    stored.getUpdatedAt(),
                    attrs.updatedAt());
            return stored.isHiddenAsConfidential() ? null : new Processed(stored, true, null);
        }
        ScmEventPayload.@Nullable IssueData previous = stored == null ? null : ScmEventPayload.IssueData.from(stored);

        User author = findAuthor(attrs.authorId(), event.user(), Objects.requireNonNull(context.providerId()));
        Long milestoneId = resolveWebhookMilestoneId(attrs.milestoneId(), Objects.requireNonNull(context.repository()));
        Issue.State issueState = convertState(attrs.state());
        // Webhook and sync must resolve both version inputs identically.
        // Otherwise an unchanged issue appears edited.
        String stateReason = resolveStateReason(issueState, attrs.duplicatedToId() != null);
        Long issueTypeId = resolveIssueTypeId(attrs.type(), Objects.requireNonNull(context.repository()));
        Issue issue = upsertIssue(
                attrs.id(),
                attrs.iid(),
                attrs.title(),
                attrs.description(),
                attrs.state(),
                issueState,
                stateReason,
                issueTypeId,
                attrs.url(),
                attrs.createdAt(),
                attrs.updatedAt(),
                attrs.closedAt(),
                author,
                milestoneId,
                Objects.requireNonNull(context.repository()),
                context,
                stored == null);

        if (issue == null) return null;

        // Update relationships
        boolean changed = updateLabels(event.labels(), issue.getLabels(), Objects.requireNonNull(context.repository()));
        changed |= updateAssignees(
                event.currentAssignees(), issue.getAssignees(), Objects.requireNonNull(context.providerId()));
        if (changed) {
            issue = issueRepository.save(issue);
        }

        return new Processed(issue, false, previous);
    }

    /** Hides the former public copy of the issue. A sync also applies this change if GitLab missed the webhook. */
    @Transactional
    public boolean purgeConfidential(GitLabIssueEventDTO event, ProcessingContext context) {
        var attrs = event.objectAttributes();
        if (attrs == null || attrs.iid() == null || attrs.id() == null) {
            return false;
        }
        int number = attrs.iid();
        long nativeId = attrs.id();
        long repositoryId = Objects.requireNonNull(context.repository()).getId();
        long providerId = Objects.requireNonNull(context.providerId());
        if (hideConfidential(repositoryId, number, providerId, nativeId, parseGitLabTimestamp(attrs.updatedAt()))) {
            return true;
        }
        issueRepository
                .findByRepositoryIdAndNumber(repositoryId, number)
                .ifPresent(stored -> identity.refuses(
                        GitLabItemIdentity.Path.CONFIDENTIAL_HOOK,
                        repositoryId,
                        number,
                        stored.getNativeId(),
                        nativeId));
        return false;
    }

    /**
     * Hides the stored public copy and moves it to the version that made the issue confidential, so a public read of
     * an older version cannot bring it back. A later public version does.
     */
    private boolean hideConfidential(
            long repositoryId, int number, long providerId, long nativeId, @Nullable Instant updatedAt) {
        // Issue-typed tombstone: a confidential-issue IID must never touch a live merge request
        // that happens to share the IID — GitLab issues and MRs are separate per-project
        // namespaces. The native ID keeps it off another issue that GitLab created at the same IID.
        int hidden = issueRepository.tombstoneConfidentialIssue(
                repositoryId, number, providerId, nativeId, updatedAt, Instant.now());
        if (hidden == 0) return false;
        log.info(
                "Tombstoned public snapshot of now-confidential issue: reason=confidential, repositoryId={}, iid={}",
                repositoryId,
                number);
        return true;
    }

    /**
     * Handles an {@code action=update} issue event. Persists the issue, publishes one
     * {@link ScmDomainEvent.IssueUpdated} carrying what the webhook's {@code changes} diff says moved and
     * which stored dates it refined, then one {@link ScmDomainEvent.IssueLabeled} per newly-added label — GitLab has no native
     * "labeled" action, so this is how the activity feed reaches parity with GitHub. An update that
     * moved only attributes the shared domain has no field name for (due date, weight, time tracking)
     * publishes nothing: the mirror is refreshed either way, and an event with an empty diff would tell
     * every consumer that something changed while naming nothing.
     */
    @Transactional
    @Nullable
    public Issue processUpdated(GitLabIssueEventDTO event, ProcessingContext context) {
        List<GitLabWebhookLabel> addedLabels = event.addedLabels();
        Set<String> changedFields = new HashSet<>(event.changedFields());
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (processed.superseded()) return issue;
        // GitLab's diff names no date; the stored row says whether this delivery refined one.
        ScmEventPayload.IssueData previous = processed.previous();
        if (previous != null) {
            changedFields.addAll(changedDates(previous, ScmEventPayload.IssueData.from(issue)));
        }
        if (!changedFields.isEmpty()) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    ScmEventPayload.IssueData.from(issue), changedFields, actorContext(event, context)));
        }
        for (GitLabWebhookLabel labelDto : addedLabels) {
            Label label = findOrCreateLabel(labelDto, Objects.requireNonNull(context.repository()));
            if (label != null) {
                eventPublisher.publishEvent(new ScmDomainEvent.IssueLabeled(
                        ScmEventPayload.IssueData.from(issue),
                        ScmEventPayload.LabelData.from(label),
                        EventContext.from(context)));
            }
        }
        return issue;
    }

    /**
     * Label data extracted from GraphQL response for sync processing.
     */
    public record SyncLabelData(
            @Nullable String globalId,
            @Nullable String title,
            @Nullable String color) {}

    /**
     * Assignee data extracted from GraphQL response for sync processing.
     */
    public record SyncAssigneeData(
            @Nullable String globalId,
            @Nullable String username,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String webUrl,
            @Nullable Boolean bot) {}

    /**
     * All data needed to sync a single GitLab issue from GraphQL.
     */
    public record SyncIssueData(
            @Nullable String globalId,
            @Nullable String iid,
            @Nullable String title,
            @Nullable String description,
            @Nullable String state,
            boolean confidential,
            @Nullable String webUrl,
            @Nullable String createdAt,
            @Nullable String updatedAt,
            @Nullable String closedAt,
            @Nullable String authorGlobalId,
            @Nullable String authorUsername,
            @Nullable String authorName,
            @Nullable String authorAvatarUrl,
            @Nullable String authorWebUrl,
            @Nullable Boolean authorBot,
            @Nullable Integer commentsCount,
            @Nullable List<SyncLabelData> syncLabels,
            @Nullable List<SyncAssigneeData> syncAssignees,
            @Nullable GitLabMilestoneDTO milestone,
            @Nullable String typeName,
            @Nullable String closedAsDuplicateOfGid) {}

    /**
     * Process a GitLab issue from GraphQL sync. A confidential issue is not stored, and a public copy stored before
     * is hidden.
     * <p>
     * Labels and assignees are resolved and persisted within this method's
     * transaction boundary to avoid detached-entity issues.
     */
    @Transactional
    public GitLabItemWrite<Issue> processFromSync(SyncIssueData data, ProcessingContext context) {
        Repository repository = Objects.requireNonNull(context.repository());
        if (data.globalId() == null
                || data.iid() == null
                || (!data.confidential() && (data.title() == null || data.state() == null))) {
            log.warn("Skipped issue processing: reason=missingRequiredData");
            return new GitLabItemWrite.Skipped<>();
        }

        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractNumericId(data.globalId());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped issue processing: reason=invalidGlobalId, gid={}", data.globalId());
            return new GitLabItemWrite.Skipped<>();
        }

        int issueNumber;
        try {
            issueNumber = Integer.parseInt(data.iid());
        } catch (NumberFormatException e) {
            log.warn("Skipped issue processing: reason=invalidIid, iid={}", data.iid());
            return new GitLabItemWrite.Skipped<>();
        }

        Long providerId = repository.getProviderId();

        if (deletedItems.contains(repository.getId(), DeletedItemKind.ISSUE, nativeId)) {
            log.debug("Skipped issue processing: reason=deletedOnGitLab, iid={}", data.iid());
            return new GitLabItemWrite.Skipped<>();
        }

        // Serialize the version check with webhook writes of this issue.
        var locked = issueRepository.lockByRepositoryIdAndNumber(repository.getId(), issueNumber);
        Optional<Issue> existingOpt = issueRepository.findByRepositoryIdAndNumber(repository.getId(), issueNumber);
        if (!data.confidential()
                && existingOpt.isPresent()
                && locked.isPresent()
                && locked.get().equals(existingOpt.get().getId())
                && GitLabItemIdentity.retireIfReplaced(issueRepository, existingOpt.get(), providerId, nativeId)) {
            existingOpt = Optional.empty();
        }
        // Identity before version: a read of another issue is never compared with this one.
        if (existingOpt.isPresent()
                && identity.refuses(
                        GitLabItemIdentity.Path.ISSUE_SYNC,
                        repository.getId(),
                        issueNumber,
                        existingOpt.get().getNativeId(),
                        nativeId)) {
            return new GitLabItemWrite.HeldByAnother<>();
        }
        Instant updatedAt = ProviderStateVersion.atStoredPrecision(parseGitLabTimestamp(data.updatedAt()));
        if (data.confidential()) {
            hideConfidential(repository.getId(), issueNumber, providerId, nativeId, updatedAt);
            return new GitLabItemWrite.Skipped<>();
        }
        // A stored result also starts a read of the notes. Keep a hidden issue out of that path.
        if (existingOpt.isPresent()
                && existingOpt.get().isHiddenAsConfidential()
                && (updatedAt == null
                        || ProviderStateVersion.cannotReplace(
                                updatedAt, existingOpt.get().getUpdatedAt()))) {
            return new GitLabItemWrite.Skipped<>();
        }
        if (existingOpt.isPresent()
                && ProviderStateVersion.refuses(
                        updatedAt,
                        existingOpt.get().getUpdatedAt(),
                        true,
                        context.observedAt(),
                        existingOpt.get().getLastSyncAt())) {
            return new GitLabItemWrite.Stored<>(existingOpt.get());
        }
        boolean isNew = existingOpt.isEmpty();
        ScmEventPayload.@Nullable IssueData previous =
                existingOpt.map(ScmEventPayload.IssueData::from).orElse(null);

        // Resolve author
        User author = findOrCreateAuthor(
                GitLabUserLookup.of(
                        data.authorGlobalId(),
                        data.authorUsername(),
                        data.authorName(),
                        data.authorAvatarUrl(),
                        data.authorWebUrl(),
                        data.authorBot()),
                providerId);

        // State mapping
        Issue.State issueState = convertState(data.state());

        Milestone milestone = milestones.findOrCreate(data.milestone(), repository);
        Long milestoneId = milestone == null ? null : milestone.getId();

        String duplicateOfGid = data.closedAsDuplicateOfGid();
        String stateReason = resolveStateReason(issueState, duplicateOfGid != null && !duplicateOfGid.isBlank());
        Long issueTypeId = resolveIssueTypeId(data.typeName(), repository);

        Instant now = Instant.now();
        var write = issueWriter.writeReusableNumber(new IssueWriter.Snapshot(
                nativeId,
                repository,
                issueNumber,
                Objects.requireNonNullElse(sanitize(data.title()), ""),
                sanitize(data.description()),
                issueState,
                data.state(),
                stateReason,
                data.webUrl(),
                null, // GitLab omits locking; null preserves the stored value through COALESCE.
                parseGitLabTimestamp(data.closedAt()),
                data.commentsCount(),
                now,
                parseGitLabTimestamp(data.createdAt()),
                updatedAt,
                author != null ? author.getId() : null,
                milestoneId,
                issueTypeId));

        Issue issue = write.stored().orElse(null);

        if (issue == null) {
            return new GitLabItemWrite.Skipped<>();
        }

        if (!write.applied()) {
            // Another issue can have taken the empty number since the lock found none; the guarded write refused it.
            if (identity.refuses(
                    GitLabItemIdentity.Path.ISSUE_SYNC,
                    repository.getId(),
                    issueNumber,
                    issue.getNativeId(),
                    nativeId)) {
                return new GitLabItemWrite.HeldByAnother<>();
            }
            return issue.isHiddenAsConfidential()
                    ? new GitLabItemWrite.Skipped<>()
                    : new GitLabItemWrite.Stored<>(issue);
        }
        issue.setProviderId(repository.getProviderId());

        // Resolve and persist labels/assignees within this transaction
        boolean changed = updateSyncLabels(data.syncLabels(), issue.getLabels(), repository);
        changed |= updateSyncAssignees(data.syncAssignees(), issue.getAssignees(), providerId);
        if (changed) {
            issue = issueRepository.save(issue);
        }

        if (isNew) {
            eventPublisher.publishEvent(
                    new ScmDomainEvent.IssueCreated(ScmEventPayload.IssueData.from(issue), EventContext.from(context)));
            log.debug("Created issue from sync: issueId={}, iid={}", nativeId, data.iid());
        } else if (previous != null) {
            ScmEventPayload.IssueData current = ScmEventPayload.IssueData.from(issue);
            Set<String> changedFields = changedReviewFields(previous, current);
            if (!changedFields.isEmpty()) {
                eventPublisher.publishEvent(
                        new ScmDomainEvent.IssueUpdated(current, changedFields, EventContext.from(context)));
            }
        }

        // A sync reports a close only when it stores one; re-reading a closed issue is no event. The ledger repair
        // backfills the activity of a close that no event reported.
        if (issueState == Issue.State.CLOSED
                && (previous == null
                        || previous.state() != Issue.State.CLOSED
                        || !Objects.equals(previous.closedAt(), issue.getClosedAt()))) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueClosed(
                    ScmEventPayload.IssueData.from(issue),
                    stateReason != null ? stateReason : "completed",
                    EventContext.from(context)));
        }

        return new GitLabItemWrite.Stored<>(issue);
    }

    private static Set<String> changedReviewFields(
            ScmEventPayload.IssueData previous, ScmEventPayload.IssueData current) {
        Set<String> changed = new HashSet<>();
        if (!previous.title().equals(current.title())) changed.add("title");
        if (!Objects.equals(previous.body(), current.body())) changed.add("body");
        if (previous.state() != current.state()) changed.add("state");
        if (!Objects.equals(previous.stateReason(), current.stateReason())) changed.add("stateReason");
        if (!Objects.equals(previous.issueType(), current.issueType())) changed.add("issueType");
        if (!Objects.equals(previous.milestone(), current.milestone())) changed.add("milestone");
        changed.addAll(changedDates(previous, current));
        if (!new HashSet<>(previous.labels()).equals(new HashSet<>(current.labels()))
                || !new HashSet<>(previous.assignees()).equals(new HashSet<>(current.assignees()))) {
            changed.add("relationships");
        }
        return changed;
    }

    /** The opening and closing dates as stored; a refinement can arrive without a change of state. */
    private static Set<String> changedDates(ScmEventPayload.IssueData previous, ScmEventPayload.IssueData current) {
        Set<String> changed = new HashSet<>();
        if (!Objects.equals(previous.createdAt(), current.createdAt())) changed.add("createdAt");
        if (!Objects.equals(previous.closedAt(), current.closedAt())) changed.add("closedAt");
        return changed;
    }

    @Transactional
    @Nullable
    public Issue processClosed(GitLabIssueEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        Issue issue = processed.issue();
        recordCloser(event, issue, context);
        if (!processed.superseded() && issue.getState() == Issue.State.CLOSED) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueClosed(
                    ScmEventPayload.IssueData.from(issue), "completed", EventContext.from(context)));
            log.debug("Closed issue: issueId={}", issue.getId());
        }
        return issue;
    }

    /** The user of a close webhook closed the work. No GitLab sync read names them. */
    private void recordCloser(GitLabIssueEventDTO event, Issue work, ProcessingContext context) {
        var attrs = event.objectAttributes();
        if (attrs == null || event.user() == null) return;
        Instant at = parseGitLabTimestamp(attrs.closedAt());
        User by = at == null ? null : findOrCreateUser(event.user(), Objects.requireNonNull(context.providerId()));
        if (at != null && by != null) actors.closed(work.getId(), at, by.getId());
    }

    @Transactional
    @Nullable
    public Issue processReopened(GitLabIssueEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        Issue issue = processed.issue();
        if (!processed.superseded() && issue.getState() == Issue.State.OPEN) {
            ScmEventPayload.IssueData issueData = ScmEventPayload.IssueData.from(issue);
            eventPublisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    issueData, Set.of("state"), reopened(event, issue, actorContext(event, context))));
            eventPublisher.publishEvent(
                    new ScmDomainEvent.IssueReopened(issueData, reopened(event, issue, EventContext.from(context))));
            log.debug("Reopened issue: issueId={}", issue.getId());
        }
        return issue;
    }

    /** {@code context} under the identity of this reopen, which the webhook dates. */
    private EventContext reopened(GitLabIssueEventDTO event, Issue issue, EventContext context) {
        var attrs = event.objectAttributes();
        return context.withSourceKey(ScmEventIdentity.transition(
                issue.getId(), "reopened", attrs == null ? null : parseGitLabTimestamp(attrs.updatedAt())));
    }

    private EventContext actorContext(GitLabIssueEventDTO event, ProcessingContext context) {
        User actor = event.user() != null && context.providerId() != null
                ? findOrCreateUser(event.user(), context.providerId())
                : null;
        return EventContext.from(context.withActorUserId(actor != null ? actor.getId() : null));
    }

    @Nullable
    private Long resolveWebhookMilestoneId(@Nullable Long gitlabMilestoneId, Repository repository) {
        if (gitlabMilestoneId == null) {
            return null;
        }
        return milestones
                .findByGitLabId(gitlabMilestoneId, repository)
                .map(Milestone::getId)
                .orElse(null);
    }

    @Nullable
    private Issue upsertIssue(
            Long rawId,
            Integer iid,
            @Nullable String title,
            @Nullable String description,
            @Nullable String nativeState,
            Issue.State issueState,
            @Nullable String stateReason,
            @Nullable Long issueTypeId,
            @Nullable String htmlUrl,
            @Nullable String createdAt,
            @Nullable String updatedAt,
            @Nullable String closedAt,
            @Nullable User author,
            @Nullable Long milestoneId,
            Repository repository,
            ProcessingContext context,
            boolean isNew) {
        if (rawId == null || iid == null) {
            log.warn("Skipped issue processing: reason=missingIdOrIid");
            return null;
        }

        long nativeId = rawId;
        int issueNumber = iid;

        Instant now = Instant.now();
        var write = issueWriter.writeReusableNumber(new IssueWriter.Snapshot(
                nativeId,
                repository,
                issueNumber,
                Objects.requireNonNullElse(sanitize(title), ""),
                sanitize(description),
                issueState,
                nativeState,
                stateReason,
                htmlUrl,
                null, // locked — not in webhook, null lets COALESCE preserve existing or default
                parseGitLabTimestamp(closedAt),
                null, // Webhooks omit comment counts; null preserves the stored value through COALESCE.
                now,
                parseGitLabTimestamp(createdAt),
                parseGitLabTimestamp(updatedAt),
                author != null ? author.getId() : null,
                milestoneId,
                issueTypeId));

        Issue issue = write.stored().orElse(null);

        if (issue != null) {
            // Another issue can have taken the empty number since the lock found none; the guarded write refused it.
            if (!write.applied()) {
                identity.refuses(
                        GitLabItemIdentity.Path.ISSUE_WEBHOOK,
                        repository.getId(),
                        issueNumber,
                        issue.getNativeId(),
                        nativeId);
                return null;
            }
            issue.setProviderId(repository.getProviderId());

            if (isNew) {
                eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(
                        ScmEventPayload.IssueData.from(issue), EventContext.from(context)));
                log.debug("Created issue: nativeId={}, iid={}", nativeId, issueNumber);
            }
        }

        return issue;
    }

    /**
     * Maps GitLab issue state string to Issue.State enum.
     */
    private static Issue.State convertState(@Nullable String state) {
        if (state == null) {
            return Issue.State.OPEN;
        }
        return switch (state.toLowerCase(Locale.ROOT)) {
            case "opened" -> Issue.State.OPEN;
            case "closed" -> Issue.State.CLOSED;
            default -> {
                log.warn("Unknown GitLab issue state '{}', defaulting to OPEN", state);
                yield Issue.State.OPEN;
            }
        };
    }

    /**
     * Updates labels from GraphQL sync data within the current transaction.
     */
    private boolean updateSyncLabels(
            @Nullable List<SyncLabelData> syncLabels, Collection<Label> currentLabels, Repository repository) {
        if (syncLabels == null) {
            return false;
        }

        Set<Label> newLabels = new HashSet<>();
        for (SyncLabelData data : syncLabels) {
            Label label = findOrCreateLabel(data.title(), data.color(), repository);
            if (label != null) {
                newLabels.add(label);
            }
        }

        if (!new HashSet<>(currentLabels).equals(newLabels)) {
            currentLabels.clear();
            currentLabels.addAll(newLabels);
            return true;
        }
        return false;
    }

    /**
     * Maps a GitLab issue state + duplicate marker ({@code closedAsDuplicateOf} in GraphQL,
     * {@code duplicated_to_id} in webhooks) to the denormalized {@code issue.state_reason} column.
     * <p>
     * Returns {@code null} for open issues.
     */
    @Nullable
    private static String resolveStateReason(Issue.State state, boolean duplicate) {
        if (state != Issue.State.CLOSED) {
            return null;
        }
        return duplicate ? "DUPLICATE" : "COMPLETED";
    }

    /**
     * Resolves the GitLab issue type — the GraphQL {@code Issue.type} enum ({@code ISSUE}, {@code TASK}, …)
     * or the webhook's {@code object_attributes.type} ({@code Issue}, {@code Task}, …) — to an
     * {@code issue_type_id} FK for the repository's owning organization.
     * <p>
     * GitLab's GraphQL enum uses {@code SCREAMING_SNAKE_CASE}; the {@code IssueType}
     * name column stores the human-readable form ({@code "Test Case"}). This method
     * humanises the enum ({@code TEST_CASE} → {@code "Test Case"}) before a
     * case-insensitive lookup. Returns {@code null} when the repository has no
     * organization or when no matching issue type exists — the upsert COALESCE
     * preserves any previously set FK.
     */
    @Nullable
    private Long resolveIssueTypeId(@Nullable String typeName, Repository repository) {
        if (typeName == null || typeName.isBlank()) {
            return null;
        }
        String humanised = humaniseTypeName(typeName);
        Organization organization = repository.getOrganization();
        if (organization == null || organization.getId() == null) {
            return null;
        }
        Optional<IssueType> orgScoped =
                issueTypeRepository.findByOrganizationIdAndNameIgnoreCase(organization.getId(), humanised);
        if (orgScoped.isPresent()) {
            return orgScoped.get().getId();
        }
        // A subgroup is its own Organization row without issue types of its own: it takes its nearest parent
        // group's type, never a sibling group's or another instance's.
        return issueTypeRepository
                .findInNearestParentGroupByName(organization.getId(), humanised)
                .map(IssueType::getId)
                .orElse(null);
    }

    /**
     * Converts a GitLab GraphQL {@code IssueType} enum value ({@code TEST_CASE})
     * to the human-readable form stored in {@code issue_type.name} ({@code "Test Case"}).
     */
    private static String humaniseTypeName(String enumValue) {
        String[] parts = enumValue.split("_", -1);
        StringBuilder sb = new StringBuilder(enumValue.length());
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (i > 0) sb.append(' ');
            sb.append(Character.toUpperCase(parts[i].charAt(0)));
            if (parts[i].length() > 1) {
                sb.append(parts[i].substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }

    /**
     * Updates assignees from GraphQL sync data within the current transaction.
     */
    private boolean updateSyncAssignees(
            @Nullable List<SyncAssigneeData> syncAssignees, Set<User> currentAssignees, Long providerId) {
        if (syncAssignees == null) {
            return false;
        }

        Set<User> newAssignees = new HashSet<>();
        for (SyncAssigneeData data : syncAssignees) {
            GitLabUserLookup lookup = GitLabUserLookup.of(
                    data.globalId(), data.username(), data.name(), data.avatarUrl(), data.webUrl(), data.bot());
            // An erased person is assigned to nothing again (#6188).
            if (isErased(lookup, providerId)) continue;
            User user = findOrCreateUser(lookup, providerId);
            if (user != null) {
                newAssignees.add(user);
            }
        }

        if (!currentAssignees.equals(newAssignees)) {
            currentAssignees.clear();
            currentAssignees.addAll(newAssignees);
            return true;
        }
        return false;
    }
}
