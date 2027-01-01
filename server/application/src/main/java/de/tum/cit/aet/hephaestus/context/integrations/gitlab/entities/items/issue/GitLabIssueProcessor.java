package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.SyncLabelData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.dto.GitLabIssueEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.sync.ProviderStateVersion;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * Handles conversion of GitLab issue data (from webhooks and GraphQL sync) to GitLabIssue entities.
 * Follows the same patterns as {@link de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor}.
 * <p>
 * Confidential issues are skipped entirely (not stored in the database).
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabIssueProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabIssueProcessor.class);

    private final GitLabIssueRepository issueRepository;
    private final GitLabMilestoneProcessor milestones;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher eventPublisher;
    private final GitLabItemIdentity identity;
    private final GitLabDeletedItems deletedItems;
    private final GitLabLabelProcessor labels;

    public GitLabIssueProcessor(
            GitLabUserService gitLabUserService,
            GitLabIssueRepository issueRepository,
            GitLabMilestoneProcessor milestones,
            EntityManager entityManager,
            ProviderUserRepository userRepository,
            ApplicationEventPublisher eventPublisher,
            GitLabItemIdentity identity,
            GitLabDeletedItems deletedItems,
            GitLabLabelProcessor labels) {
        super(gitLabUserService, userRepository);
        this.issueRepository = issueRepository;
        this.milestones = milestones;
        this.entityManager = entityManager;
        this.eventPublisher = eventPublisher;
        this.identity = identity;
        this.deletedItems = deletedItems;
        this.labels = labels;
    }

    @Transactional
    @Nullable
    public GitLabIssue process(GitLabIssueEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        GitLabIssue issue = processed.issue();
        boolean opening = "open".equals(context.webhookAction()) && processed.previous() != null;
        if (opening && issue.getState() == GitLabIssue.State.OPENED && issue.getDeletedAt() == null) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(
                    payload(issue), context.event().withoutReport()));
        }
        return issue;
    }

    /**
     * What a webhook did to its issue.
     *
     * @param previous the issue as stored before this webhook, read under its lock; null when none was stored
     */
    private record Processed(GitLabIssue issue, boolean superseded, ScmEventPayload.@Nullable IssueData previous) {}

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
        long repositoryId = context.project().getId();
        if (deletedItems.contains(repositoryId, GitLabDeletedItem.Kind.ISSUE, attrs.id())) {
            log.debug("Skipped issue event: reason=deletedOnGitLab, iid={}", attrs.iid());
            return null;
        }
        // An older webhook would restore older work (sync-lifecycle.mdx). The row lock makes the compare and the write
        // after it one step.

        var row = claim(context, attrs.iid(), attrs.id());
        GitLabIssue stored = row.issue().orElse(null);
        if (stored == null) return null;
        // Identity before version: a webhook about another issue is never compared with this one.
        if (identity.refuses(
                GitLabItemIdentity.Path.ISSUE_WEBHOOK, repositoryId, attrs.iid(), stored.getNativeId(), attrs.id())) {
            return null;
        }

        Instant incoming = ProviderStateVersion.atStoredPrecision(parseGitLabTimestamp(attrs.updatedAt()));
        if (stored.getDeletedAt() != null
                && (incoming == null
                        || (!stored.isConfidential()
                                && ProviderStateVersion.cannotReplace(
                                        incoming.truncatedTo(ChronoUnit.SECONDS), stored.getDeletedAt())))) return null;
        boolean filling = !row.created() && stored.getTitle() == null;
        if (ProviderStateVersion.isOlder(incoming, stored.getUpdatedAt())
                || ((!filling || stored.isConfidential())
                        && ProviderStateVersion.cannotReplace(incoming, stored.getUpdatedAt()))) {
            if (stored.getDeletedAt() != null || filling) return null;
            boolean current = incoming != null
                    && incoming.equals(stored.getUpdatedAt())
                    && stored.getState() == GitLabIssue.State.of(attrs.state())
                    && Objects.equals(sanitize(attrs.title()), stored.getTitle())
                    && Objects.equals(sanitize(attrs.description()), stored.getDescription());
            return new Processed(stored, !current, payload(stored));
        }
        var previous = row.created() || filling ? null : payload(stored);
        ProviderUser author = findAuthor(attrs.authorId(), event.user(), context.serverId());

        GitLabIssue issue = stored;
        apply(
                issue,
                context,
                attrs.id(),
                attrs.iid(),
                attrs.title(),
                attrs.description(),
                attrs.url(),
                attrs.type(),
                attrs.state(),
                attrs.duplicatedToId() != null,
                parseGitLabTimestamp(attrs.createdAt()),
                incoming,
                parseGitLabTimestamp(attrs.closedAt()),
                author,
                milestones.stored(attrs.milestoneId(), context.project()));
        labels.replace(
                issue.getLabels(),
                event.labels() == null
                        ? null
                        : event.labels().stream().map(SyncLabelData::from).toList(),
                context.project());
        updateAssignees(event.currentAssignees(), issue.getAssignees(), context.serverId());
        issue = store(issue);
        if (row.created())
            eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(payload(issue), context.event()));
        return new Processed(issue, filling, previous);
    }

    private record Claim(Optional<GitLabIssue> issue, boolean created) {}

    private Claim claim(ProcessingContext context, int iid, long nativeId) {
        long projectId = context.project().getId();
        var existing = locked(context, iid, nativeId);
        if (existing.isPresent()) return new Claim(existing, false);
        boolean created = issueRepository.insertIfAbsent(context.serverId(), nativeId, projectId, iid) == 1;
        return new Claim(locked(context, iid, nativeId), created);
    }

    private Optional<GitLabIssue> locked(ProcessingContext context, int iid, long nativeId) {
        long projectId = context.project().getId();
        return issueRepository
                .lock(projectId, iid)
                .or(() -> issueRepository.lockHidden(projectId, iid, context.serverId(), nativeId));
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
        long repositoryId = context.project().getId();
        if (hideConfidential(context, number, nativeId, parseGitLabTimestamp(attrs.updatedAt()))) {
            return true;
        }
        issueRepository
                .findByProject_IdAndIidAndDeletedAtIsNull(repositoryId, number)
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
            ProcessingContext context, int number, long nativeId, @Nullable Instant updatedAt) {
        var issue = locked(context, number, nativeId).orElse(null);
        if (issue == null
                || issue.getNativeId() != nativeId
                || issue.getServerId() != context.serverId()
                || (updatedAt != null && ProviderStateVersion.isOlder(updatedAt, issue.getUpdatedAt()))
                || (issue.isConfidential()
                        && (updatedAt == null || ProviderStateVersion.cannotReplace(updatedAt, issue.getUpdatedAt()))))
            return false;
        if (issue.getDeletedAt() == null) issue.setDeletedAt(Instant.now());
        issue.setConfidential(true);
        if (updatedAt != null) issue.setUpdatedAt(updatedAt);
        store(issue);
        log.info(
                "Tombstoned public snapshot of now-confidential issue: reason=confidential, repositoryId={}, iid={}",
                context.project().getId(),
                number);
        return true;
    }

    /**
     * Handles an {@code action=update} issue event. Persists the issue and publishes one
     * {@link ScmDomainEvent.IssueUpdated} carrying what the webhook's {@code changes} diff says moved and
     * which stored dates it refined. An update that moved only attributes the shared domain has no field name for
     * (due date, weight, time tracking) publishes nothing: the mirror is refreshed either way, and an event with an
     * empty diff would tell every consumer that something changed while naming nothing.
     */
    @Transactional
    @Nullable
    public GitLabIssue processUpdated(GitLabIssueEventDTO event, ProcessingContext context) {
        Set<String> changedFields = new HashSet<>(event.changedFields());
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        GitLabIssue issue = processed.issue();
        if (processed.superseded()) return issue;
        // GitLab's diff names no date; the stored row says whether this delivery refined one.
        ScmEventPayload.IssueData previous = processed.previous();
        if (previous != null) {
            changedFields.addAll(changedDates(previous, payload(issue)));
        }
        if (!changedFields.isEmpty() || event.changes() == null) {
            eventPublisher.publishEvent(
                    new ScmDomainEvent.IssueUpdated(payload(issue), changedFields, actorContext(event, context))
                            .since(previous));
        }
        return issue;
    }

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
            @Nullable List<GitLabUserLookup> syncAssignees,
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
    public GitLabItemWrite<GitLabIssue> processFromSync(SyncIssueData data, ProcessingContext context) {
        Project repository = context.project();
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

        Long serverId = repository.getServerId();

        if (deletedItems.contains(repository.getId(), GitLabDeletedItem.Kind.ISSUE, nativeId)) {
            log.debug("Skipped issue processing: reason=deletedOnGitLab, iid={}", data.iid());
            return new GitLabItemWrite.Skipped<>();
        }

        // Serialize the version check with webhook writes of this issue.

        var row = data.confidential()
                ? new Claim(locked(context, issueNumber, nativeId), false)
                : claim(context, issueNumber, nativeId);
        var issue = row.issue().orElse(null);
        if (issue == null) return new GitLabItemWrite.Skipped<>();
        // Identity before version: a read of another issue is never compared with this one.
        if (identity.refuses(
                GitLabItemIdentity.Path.ISSUE_SYNC, repository.getId(), issueNumber, issue.getNativeId(), nativeId)) {
            return new GitLabItemWrite.HeldByAnother<>();
        }
        Instant updatedAt = ProviderStateVersion.atStoredPrecision(parseGitLabTimestamp(data.updatedAt()));
        if (data.confidential()) {
            hideConfidential(context, issueNumber, nativeId, updatedAt);
            return new GitLabItemWrite.Skipped<>();
        }
        // A stored result also starts a read of the notes. Keep a hidden issue out of that path.
        if (issue.isConfidential()
                && (updatedAt == null || ProviderStateVersion.cannotReplace(updatedAt, issue.getUpdatedAt()))) {
            return new GitLabItemWrite.Skipped<>();
        }

        boolean filling = !row.created() && issue.getTitle() == null;
        if (filling && ProviderStateVersion.isOlder(updatedAt, issue.getUpdatedAt()))
            return new GitLabItemWrite.Skipped<>();
        if (!filling
                && ProviderStateVersion.refuses(
                        updatedAt, issue.getUpdatedAt(), true, context.observedAt(), issue.getLastSyncAt())) {
            if (updatedAt != null && updatedAt.equals(issue.getUpdatedAt()) && !issue.isConfidential()) {
                eventPublisher.publishEvent(new ScmDomainEvent.IssueUpdated(payload(issue), Set.of(), context.event()));
            }
            return new GitLabItemWrite.Stored<>(issue);
        }
        boolean isNew = row.created();
        var previous = isNew || filling ? null : payload(issue);
        // Resolve author
        ProviderUser author = findOrCreateAuthor(
                GitLabUserLookup.of(
                        data.authorGlobalId(),
                        data.authorUsername(),
                        data.authorName(),
                        data.authorAvatarUrl(),
                        data.authorWebUrl(),
                        data.authorBot()),
                serverId);

        String duplicate = data.closedAsDuplicateOfGid();
        apply(
                issue,
                context,
                nativeId,
                issueNumber,
                data.title(),
                data.description(),
                data.webUrl(),
                data.typeName(),
                data.state(),
                duplicate != null && !duplicate.isBlank(),
                parseGitLabTimestamp(data.createdAt()),
                updatedAt,
                parseGitLabTimestamp(data.closedAt()),
                author,
                milestones.findOrCreate(data.milestone(), repository));
        if (data.commentsCount() != null) issue.setUserNotesCount(data.commentsCount());
        issue.setReadWholeAt(context.observedAt());
        labels.replace(issue.getLabels(), data.syncLabels(), repository);
        updateSyncAssignees(data.syncAssignees(), issue.getAssignees(), serverId);
        issue = store(issue);
        if (filling) return new GitLabItemWrite.Stored<>(issue);
        var issueState = issue.getState();
        String stateReason = resolveStateReason(issueState, issue.isClosedAsDuplicate());
        if (isNew) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueCreated(payload(issue), context.event()));
            log.debug("Created issue from sync: issueId={}, iid={}", nativeId, data.iid());
        } else if (previous != null) {
            ScmEventPayload.IssueData current = payload(issue);
            Set<String> changedFields = changedReviewFields(previous, current);
            // Without a provider date or a diff, the snapshot proves no new observation.
            if (updatedAt != null || !changedFields.isEmpty()) {
                eventPublisher.publishEvent(
                        new ScmDomainEvent.IssueUpdated(current, changedFields, context.event()).since(previous));
            }
        }

        // A sync reports a close only when it stores one; re-reading a closed issue is no event.
        if (issueState == GitLabIssue.State.CLOSED
                && (previous == null
                        || !previous.state().name().equals("CLOSED")
                        || !Objects.equals(previous.closedAt(), issue.getClosedAt()))) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueClosed(
                    payload(issue), stateReason != null ? stateReason : "completed", context.event()));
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
                || !new HashSet<>(previous.assigneeIds()).equals(new HashSet<>(current.assigneeIds()))) {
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
    public GitLabIssue processClosed(GitLabIssueEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        GitLabIssue issue = processed.issue();
        recordCloser(event, issue, context);
        if (!processed.superseded() && issue.getState() == GitLabIssue.State.CLOSED) {
            eventPublisher.publishEvent(new ScmDomainEvent.IssueClosed(payload(issue), "completed", context.event()));
            log.debug("Closed issue: issueId={}", issue.getId());
        }
        return issue;
    }

    /** The user of a close webhook closed the work. No GitLab sync read names them. */
    private void recordCloser(GitLabIssueEventDTO event, GitLabIssue work, ProcessingContext context) {
        var attrs = event.objectAttributes();
        if (attrs == null || event.user() == null) return;
        Instant at = parseGitLabTimestamp(attrs.closedAt());
        ProviderUser by = at == null ? null : findOrCreateUser(event.user(), context.serverId());
        if (at != null
                && by != null
                && sameClose(at, work.getClosedAt())
                && work.getState() == GitLabIssue.State.CLOSED) {
            work.setClosedBy(by);
            store(work);
        }
    }

    @Transactional
    @Nullable
    public GitLabIssue processReopened(GitLabIssueEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        GitLabIssue issue = processed.issue();
        if (!processed.superseded() && issue.getState() == GitLabIssue.State.OPENED) {
            ScmEventPayload.IssueData issueData = payload(issue);
            eventPublisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                            issueData, Set.of("state"), reopened(event, issue, actorContext(event, context)))
                    .since(processed.previous()));
            eventPublisher.publishEvent(
                    new ScmDomainEvent.IssueReopened(issueData, reopened(event, issue, context.event())));
            log.debug("Reopened issue: issueId={}", issue.getId());
        }
        return issue;
    }

    /** {@code context} under the identity of this reopen, which the webhook dates. */
    private EventContext reopened(GitLabIssueEventDTO event, GitLabIssue issue, EventContext context) {
        var attrs = event.objectAttributes();
        return context.withSourceKey(ScmEventIdentity.transition(
                issue.getId(), "reopened", attrs == null ? null : parseGitLabTimestamp(attrs.updatedAt())));
    }

    private EventContext actorContext(GitLabIssueEventDTO event, ProcessingContext context) {
        ProviderUser actor = event.user() != null ? findOrCreateUser(event.user(), context.serverId()) : null;
        return context.withActorUserId(actor != null ? actor.getId() : null).event();
    }

    private void apply(
            GitLabIssue issue,
            ProcessingContext context,
            long nativeId,
            int iid,
            @Nullable String title,
            @Nullable String description,
            @Nullable String url,
            @Nullable String type,
            @Nullable String state,
            boolean duplicate,
            @Nullable Instant created,
            @Nullable Instant updated,
            @Nullable Instant closed,
            @Nullable ProviderUser author,
            @Nullable GitLabMilestone milestone) {
        issue.setProject(context.project());
        issue.setServerId(context.serverId());
        issue.setNativeId(nativeId);
        issue.setIid(iid);
        if (!issue.isAuthoredTextErased()) {
            issue.setTitle(Objects.requireNonNullElse(sanitize(title), ""));
            issue.setDescription(sanitize(description));
            issue.setWebUrl(url);
            if (author != null) issue.setAuthor(author);
        }
        if (type != null && !type.isBlank())
            issue.setType(
                    type.contains("_") || type.equals(type.toUpperCase(Locale.ROOT)) ? humaniseTypeName(type) : type);
        issue.setState(GitLabIssue.State.of(state));
        issue.setStateObservedAt(context.observedAt());
        issue.setClosedAsDuplicate(duplicate);
        if (!sameClose(closed, issue.getClosedAt())) issue.setClosedBy(null);
        issue.setClosedAt(closed);
        issue.setMilestone(milestone);
        if (issue.getCreatedAt() == null) issue.setCreatedAt(created);
        issue.setUpdatedAt(updated);
        issue.setLastSyncAt(Instant.now());
        issue.setDeletedAt(null);
        issue.setConfidential(false);
    }

    private static boolean sameClose(@Nullable Instant first, @Nullable Instant second) {
        return first != null && second != null && first.getEpochSecond() == second.getEpochSecond();
    }

    private GitLabIssue store(GitLabIssue issue) {
        var saved = issueRepository.saveAndFlush(issue);
        entityManager.refresh(saved);
        return saved;
    }

    private static ScmEventPayload.IssueData payload(GitLabIssue issue) {
        return GitLabPayloads.issue(issue);
    }

    @Nullable
    private static String resolveStateReason(GitLabIssue.@Nullable State state, boolean duplicate) {
        if (state != GitLabIssue.State.CLOSED) {
            return null;
        }
        return duplicate ? "DUPLICATE" : "COMPLETED";
    }

    /**
     * Converts a GitLab GraphQL {@code IssueType} enum value ({@code TEST_CASE})
     * to the human-readable form stored on the issue ({@code "Test Case"}).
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
}
