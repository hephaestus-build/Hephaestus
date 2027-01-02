package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness.forgetReadiness;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness.isSettling;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness.mergeMismatch;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness.recordReviewSnapshot;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderStateVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.ListedItems;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.SyncLabelData;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.label.GitLabLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestBefore;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestWriter;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestReviewerDTO;
import de.tum.cit.aet.hephaestus.context.sync.scm.ScmWorkItemIndex;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * Stores GitLab merge requests from webhooks and GraphQL sync. {@link GitLabMergeRequestReadiness} records what GitLab
 * says about merging them, the approvals included.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMergeRequestProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabMergeRequestProcessor.class);

    private final MergeRequestRepository mergeRequests;
    private final MergeRequestWriter writer;
    private final GitLabMergeRequestReadiness readiness;
    private final GitLabMilestoneProcessor milestones;
    private final GitLabLabelProcessor labels;
    private final GitLabIssueRepository issues;
    private final ScmWorkItemIndex index;
    private final ApplicationEventPublisher eventPublisher;
    private final GitLabItemIdentity identity;
    private final GitLabDeletedItems deletedItems;

    public GitLabMergeRequestProcessor(
            GitLabUserService gitLabUserService,
            ProviderUserRepository userRepository,
            MergeRequestRepository mergeRequests,
            MergeRequestWriter writer,
            GitLabMergeRequestReadiness readiness,
            GitLabMilestoneProcessor milestones,
            GitLabLabelProcessor labels,
            GitLabIssueRepository issues,
            ScmWorkItemIndex index,
            ApplicationEventPublisher eventPublisher,
            GitLabItemIdentity identity,
            GitLabDeletedItems deletedItems) {
        super(gitLabUserService, userRepository);
        this.mergeRequests = mergeRequests;
        this.writer = writer;
        this.readiness = readiness;
        this.milestones = milestones;
        this.labels = labels;
        this.issues = issues;
        this.index = index;
        this.eventPublisher = eventPublisher;
        this.identity = identity;
        this.deletedItems = deletedItems;
    }

    /**
     * Whether the sync has to read what the merge request closes: on first sight, and whenever the merge request moved
     * since the stored row. The set of links changes only with the merge request. A list that nobody read to its end for
     * the stored content is read again.
     */
    @Transactional(readOnly = true)
    public boolean closingIssuesStale(Project project, int iid, @Nullable String updatedAt) {
        Instant seen = parseGitLabTimestamp(updatedAt);
        return mergeRequests
                .findByProject_IdAndIidAndDeletedAtIsNull(project.getId(), iid)
                .map(stored -> seen == null
                        || !seen.equals(stored.getUpdatedAt())
                        || stored.currentClosingIssuesListed() == null)
                .orElse(true);
    }

    /**
     * The version of merge request {@code iid} stored when a webhook's transaction ends: what a read made after it,
     * outside that transaction, still has to describe. Empty when nothing is stored, or when the row at {@code iid}
     * holds another merge request than the webhook's {@code nativeId}: nothing the webhook asks GitLab about then
     * belongs to the stored one ({@link GitLabItemIdentity}).
     */
    @Transactional
    public Optional<StoredVersion> storedVersion(Project project, int iid, long nativeId) {
        return mergeRequests
                .lock(project.getId(), iid)
                .filter(stored -> stored.getNativeId() == nativeId)
                .map(stored -> new StoredVersion(nativeId, stored.getHeadSha(), stored.getUpdatedAt()));
    }

    /** A stored merge request's identity, head and GitLab {@code updated_at}, as {@link #storedVersion} captured them. */
    public record StoredVersion(
            long nativeId, @Nullable String head, @Nullable Instant updatedAt) {}

    /**
     * Replaces what the record says a merge request closes with GitLab's current statement, read from
     * the closes-issues route after a webhook: the sync compares {@code updatedAt} against the value
     * that webhook stored, so it would not read the links for this change. A statement read for {@code readFor}
     * changes nothing once another event or a sync stored a newer version, which reads the links itself.
     *
     * <p>The accepted local update retains the initiating delivery's source and actor. Its event time follows
     * the context, and its stored version still fences a late read.
     *
     * @param context null for a review that reads the links for itself, so that it does not start another one
     */
    @Transactional
    public void replaceClosingIssues(
            long workspaceId,
            Project project,
            int iid,
            List<GitLabClosingIssueClient.IssueRef> closingIssues,
            StoredVersion readFor,
            @Nullable ProcessingContext context) {
        mergeRequests
                .lock(project.getId(), iid)
                .filter(stored -> stored.getNativeId() == readFor.nativeId()
                        && Objects.equals(stored.getHeadSha(), readFor.head())
                        && Objects.equals(stored.getUpdatedAt(), readFor.updatedAt()))
                .ifPresent(stored -> {
                    boolean changed = closes(workspaceId, project, stored, closingIssues);
                    MergeRequest saved = store(stored);
                    if (changed && context != null) {
                        eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                                GitLabPayloads.pullRequest(saved),
                                Set.of("relationships", ScmItemEvents.CLOSING_ISSUES_FIELD),
                                context.event()));
                    }
                });
    }

    private boolean closes(
            long workspace, Project project, MergeRequest request, List<GitLabClosingIssueClient.IssueRef> closing) {
        request.observeClosingIssues(closing.size());
        return request.getUpdatedAt() != null
                && index.closes(
                        workspace,
                        project.getId(),
                        request.getId(),
                        request.getUpdatedAt(),
                        "closesIssues",
                        resolveLocalIssues(project, closing).stream()
                                .map(GitLabIssue::getId)
                                .toList());
    }

    private Set<GitLabIssue> resolveLocalIssues(Project project, List<GitLabClosingIssueClient.IssueRef> references) {
        if (references.isEmpty()) return Set.of();
        var ids = references.stream().map(GitLabClosingIssueClient.IssueRef::id).toList();
        var expected = Set.copyOf(references);
        Set<GitLabIssue> found = new HashSet<>();
        for (var issue : issues.findByServerIdAndNativeIdIn(project.getServerId(), ids)) {
            if (!Objects.equals(project.getId(), issue.getProject().getId())
                    || issue.getDeletedAt() != null
                    || issue.isConfidential()) continue;
            var target =
                    new GitLabClosingIssueClient.IssueRef(issue.getNativeId(), project.getNativeId(), issue.getIid());
            if (expected.contains(target)) found.add(issue);
        }
        return found;
    }

    /** A reviewer in sync data, with GitLab's {@code MergeRequestReviewState} for them when it gave one. */
    public record SyncReviewerData(
            GitLabUserLookup user, @Nullable String reviewState) {}

    /**
     * @param approved GitLab's {@code approved}; null where the read did not capture it
     * @param baseSha the diff base GitLab paired with {@code diffHeadSha}; null where the read did not capture that pair
     * @param closingIssues the native identities of GitLab's closing candidates for the MR, from the REST closes-issues route;
     *     null when this sync did not read them, which leaves the stored set alone
     */
    public record SyncMergeRequestData(
            @Nullable String globalId,
            @Nullable String iid,
            @Nullable String title,
            @Nullable String description,
            @Nullable String state,
            @Nullable Boolean draft,
            @Nullable Boolean mergeable,
            @Nullable String detailedMergeStatus,
            @Nullable Boolean approved,
            @Nullable String webUrl,
            @Nullable String createdAt,
            @Nullable String updatedAt,
            @Nullable String closedAt,
            @Nullable String mergedAt,
            @Nullable Integer commitCount,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer fileCount,
            @Nullable String sourceBranch,
            @Nullable String targetBranch,
            @Nullable String diffHeadSha,
            @Nullable String baseSha,
            @Nullable String mergeCommitSha,
            @Nullable Boolean discussionLocked,
            @Nullable Integer commentsCount,
            @Nullable String authorGlobalId,
            @Nullable String authorUsername,
            @Nullable String authorName,
            @Nullable String authorAvatarUrl,
            @Nullable String authorWebUrl,
            @Nullable String authorPublicEmail,
            @Nullable Boolean authorBot,
            @Nullable String mergeUserGlobalId,
            @Nullable String mergeUserUsername,
            @Nullable String mergeUserName,
            @Nullable String mergeUserAvatarUrl,
            @Nullable String mergeUserWebUrl,
            @Nullable String mergeUserPublicEmail,
            @Nullable Boolean mergeUserBot,
            @Nullable List<SyncLabelData> syncLabels,
            @Nullable List<GitLabUserLookup> syncAssignees,
            @Nullable List<SyncReviewerData> syncReviewers,
            @Nullable List<GitLabUserLookup> syncApprovers,
            @Nullable List<GitLabUserLookup> syncParticipants,
            @Nullable GitLabMilestoneDTO milestone,
            GitLabHeadPipeline headPipeline,
            @Nullable List<GitLabClosingIssueClient.IssueRef> closingIssues,
            GitLabApprovalClient.@Nullable Snapshot approvalRows) {}

    /**
     * Process a GitLab merge request webhook event (open/update).
     * <p>
     * Returns the stored row if the webhook is stale (event's {@code updatedAt}
     * is not newer than the stored value), changing at most its reviewers. This allows callers
     * to still publish lifecycle events while preventing stale data from
     * overwriting newer sync data or M:N relationships.
     * <p>
     * Detects draft-to-ready and ready-to-draft transitions on UPDATE events
     * and emits {@link ScmDomainEvent.PullRequestReady} or {@link ScmDomainEvent.PullRequestDrafted}.
     * The changes in the webhook must name both values. Learning an unknown state proves no transition.
     */
    @Transactional
    @Nullable
    public MergeRequest process(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        recordReviewRequests(event, processed, context);
        return processed.mergeRequest();
    }

    /** GitLab dates a request only by the merge request's own update. */
    private void recordReviewRequests(
            GitLabMergeRequestEventDTO event, Processed processed, ProcessingContext context) {
        var mergeRequest = processed.mergeRequest();
        var asked = event.askedReviewers();
        var removed = event.removedReviewers();
        var attrs = event.objectAttributes();
        Instant at = attrs == null ? null : parseGitLabTimestamp(attrs.updatedAt());
        if ((asked.isEmpty() && removed.isEmpty()) || at == null) return;
        long serverId = context.serverId();
        ProviderUser by = event.user() == null ? null : findOrCreateUser(event.user(), serverId);
        var newly = readiness.recordRequests(mergeRequest, people(asked, serverId), at, by);
        if (processed.silent()) return;
        var data = GitLabPayloads.pullRequest(mergeRequest);
        var acted = context.withActorUserId(by == null ? null : by.getId()).event();
        for (ProviderUser person : newly) {
            var key = ScmEventIdentity.request(mergeRequest.getId(), "review_requested", false, person.getId(), at);
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestReviewRequested(data, person.getId(), at, acted.withSourceKey(key)));
        }
        for (GitLabWebhookUser named : removed) {
            Long id = named.id();
            if (id == null || gitLabUserService.erased(serverId, id)) continue;
            // A delivery reads from GitLab only the people who are listed now, so this person has the stored row.
            ProviderUser person =
                    userRepository.findByNativeIdAndServerId(id, serverId).orElse(null);
            if (person == null) continue;
            var key = ScmEventIdentity.request(mergeRequest.getId(), "request_removed", false, person.getId(), at);
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestReviewRequestRemoved(data, person.getId(), acted.withSourceKey(key)));
        }
    }

    private List<ProviderUser> people(List<GitLabWebhookUser> named, long serverId) {
        List<ProviderUser> people = new ArrayList<>();
        for (var person : named) {
            ProviderUser user = findOrCreateUser(person, serverId);
            if (user != null) people.add(user);
        }
        return people;
    }

    /**
     * What a webhook did to its merge request.
     *
     * @param before the state in which the merge request was stored before this webhook, read under its lock. Null when
     *     none was stored.
     * @param silent the webhook filled a row that was only named. It reports nothing.
     */
    private record Processed(MergeRequest mergeRequest, MergeRequest.@Nullable State before, boolean silent) {}

    /** The locked row of the merge request, and whether this transaction made it. */
    private record Claim(@Nullable MergeRequest row, boolean created) {}

    private Claim claim(Project project, int iid, long nativeId) {
        var existing = locked(project, iid, nativeId);
        if (existing.isPresent()) return new Claim(existing.get(), false);
        boolean created = mergeRequests.insertIfAbsent(project.getServerId(), nativeId, project.getId(), iid) == 1;
        return new Claim(locked(project, iid, nativeId).orElse(null), created);
    }

    /** The row that has the number now. If none has it, the deleted row of this merge request. */
    private Optional<MergeRequest> locked(Project project, int iid, long nativeId) {
        return mergeRequests
                .lock(project.getId(), iid)
                .or(() -> mergeRequests.lockHidden(project.getId(), iid, project.getServerId(), nativeId));
    }

    private MergeRequest store(MergeRequest mergeRequest) {
        return mergeRequests.saveAndFlush(mergeRequest);
    }

    /** Null when the webhook is skipped, or refused because its number holds another merge request. */
    @Nullable
    private Processed processInternal(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        var attrs = event.objectAttributes();
        if (attrs == null || attrs.id() == null || attrs.iid() == null) {
            log.warn("Skipped merge request event with missing object attributes or identifiers");
            return null;
        }
        if (event.isConfidential()) {
            log.debug("Skipped confidential merge request: iid={}", attrs.iid());
            return null;
        }
        Project project = context.project();
        long serverId = context.serverId();
        if (deletedItems.contains(project.getId(), GitLabDeletedItem.Kind.MERGE_REQUEST, attrs.id())) {
            log.debug("Skipped merge request event: reason=deletedOnGitLab, iid={}", attrs.iid());
            return null;
        }

        // The row lock makes the compare and the write after it one step.
        Claim claim = claim(project, attrs.iid(), attrs.id());
        MergeRequest stored = claim.row();
        if (stored == null) {
            log.debug("Skipped merge request event: reason=noRowForIdentity, iid={}", attrs.iid());
            return null;
        }
        // Identity before version and before any reviewer, push or approval: those belong to the stored one.
        if (identity.refuses(
                GitLabItemIdentity.Path.MERGE_REQUEST_WEBHOOK,
                project.getId(),
                attrs.iid(),
                stored.getNativeId(),
                attrs.id())) {
            return null;
        }
        Instant eventUpdatedAt = parseGitLabTimestamp(attrs.updatedAt());
        if (stored.getDeletedAt() != null && ListedItems.keepsHidden(stored.getDeletedAt(), eventUpdatedAt)) {
            log.debug(
                    "Skipped webhook of a deleted merge request: iid={}, eventUpdatedAt={}",
                    attrs.iid(),
                    eventUpdatedAt);
            return null;
        }
        boolean isNew = claim.created();
        // A row that was only named, or that an upgrade left without its words, takes the whole webhook.
        boolean filling = !isNew && stored.getTitle() == null;
        boolean known = !isNew && !filling;
        MergeRequest.State before = known ? stored.getState() : null;
        String previousHead = known ? stored.getHeadSha() : null;
        String head = attrs.lastCommit() != null ? attrs.lastCommit().id() : null;
        if (known) {
            boolean continuesHead = "update".equals(attrs.action())
                    && attrs.oldrev() != null
                    && attrs.oldrev().equals(stored.getHeadSha())
                    && head != null
                    && eventUpdatedAt != null
                    && eventUpdatedAt.equals(stored.getUpdatedAt());
            if (!continuesHead && ProviderStateVersion.cannotReplace(eventUpdatedAt, stored.getUpdatedAt())) {
                // The reviewer list still applies unless the payload is older, as
                // sync-lifecycle.mdx § Reviewer lists are dated snapshots explains.
                if (!ProviderStateVersion.isOlder(eventUpdatedAt, stored.getUpdatedAt())
                        && updateRequestedReviewers(event.currentReviewers(), stored, context)) {
                    stored = store(stored);
                }
                log.debug(
                        "Skipped stale MR webhook: nativeId={}, existingUpdatedAt={}, eventUpdatedAt={}",
                        attrs.id(),
                        stored.getUpdatedAt(),
                        eventUpdatedAt);
                if (eventUpdatedAt != null
                        && eventUpdatedAt.equals(stored.getUpdatedAt())
                        && stored.getDeletedAt() == null
                        && (attrs.draft() == null
                                || stored.getDraft() == null
                                || attrs.draft().equals(stored.getDraft()))
                        && stored.getState() == MergeRequest.State.of(attrs.state())
                        && (head == null || head.equals(stored.getHeadSha()))) {
                    if (stored.getDraft() == null && attrs.draft() != null) {
                        stored.setDraft(attrs.draft());
                        stored = store(stored);
                    }
                    reportWebhook(event, context, stored, attrs.oldrev());
                } else if ("open".equals(attrs.action())
                        && before == MergeRequest.State.OPENED
                        && stored.getDeletedAt() == null) {
                    eventPublisher.publishEvent(new ScmDomainEvent.PullRequestCreated(
                            GitLabPayloads.pullRequest(stored), context.event().withoutReport()));
                }
                return new Processed(stored, before, false);
            }
        }

        ProviderUser author = findAuthor(attrs.authorId(), event.user(), serverId);
        MergeRequest.State state = MergeRequest.State.of(attrs.state());
        // GitLab webhooks give no closedAt for a merged merge request. The merge closed it.
        Instant mergedAt = parseGitLabTimestamp(attrs.mergedAt());
        Instant closedAt = parseGitLabTimestamp(attrs.closedAt());
        if (closedAt == null && state == MergeRequest.State.MERGED) closedAt = mergedAt;
        var result = writer.write(
                stored,
                new MergeRequestWriter.Change(
                        project,
                        attrs.id(),
                        attrs.iid(),
                        attrs.title(),
                        attrs.description(),
                        state,
                        attrs.url(),
                        parseGitLabTimestamp(attrs.createdAt()),
                        eventUpdatedAt,
                        closedAt,
                        author,
                        milestones.stored(attrs.milestoneId(), project),
                        attrs.draft(),
                        mergedAt,
                        resolveWebhookMergeUser(event, serverId),
                        attrs.mergeCommitSha(),
                        attrs.sourceBranch(),
                        attrs.targetBranch(),
                        head,
                        MergeRequestWriter.Counts.OMITTED,
                        Instant.now()));
        if (!result.applied()) return null;
        MergeRequest mergeRequest = result.stored();

        labels.replace(
                mergeRequest.getLabels(),
                event.labels() == null
                        ? null
                        : event.labels().stream().map(SyncLabelData::from).toList(),
                project);
        updateAssignees(event.currentAssignees(), mergeRequest.getAssignees(), serverId);
        updateRequestedReviewers(event.currentReviewers(), mergeRequest, context);
        // GitLab can omit oldrev, so a changed stored head also proves a push.
        // oldrev still identifies a push when sync has already stored the new head.
        boolean pushed = known
                && head != null
                && (attrs.oldrev() != null || (previousHead != null && !previousHead.equals(head)));
        if (pushed) forgetReadiness(mergeRequest);
        mergeRequest = store(mergeRequest);
        if (filling) return new Processed(mergeRequest, null, true);

        if (isNew) {
            eventPublisher.publishEvent(
                    new ScmDomainEvent.PullRequestCreated(GitLabPayloads.pullRequest(mergeRequest), context.event()));
        } else {
            reportWebhook(
                    event, context, mergeRequest, pushed && attrs.oldrev() == null ? previousHead : attrs.oldrev());
        }
        return new Processed(mergeRequest, before, false);
    }

    private void reportWebhook(
            GitLabMergeRequestEventDTO event,
            ProcessingContext context,
            MergeRequest mergeRequest,
            @Nullable String before) {
        var attrs = Objects.requireNonNull(event.objectAttributes());
        var data = GitLabPayloads.pullRequest(mergeRequest);
        var eventCtx = context.event();
        if ("open".equals(attrs.action()) && mergeRequest.getState() == MergeRequest.State.OPENED) {
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestCreated(data, eventCtx.withoutReport()));
            return;
        }
        var changes = event.changes();
        String head = attrs.lastCommit() == null ? null : attrs.lastCommit().id();
        if (Objects.equals(sanitize(attrs.title()), mergeRequest.getTitle())
                && Objects.equals(sanitize(attrs.description()), mergeRequest.getDescription())) {
            var fields = changes == null ? Set.<String>of() : changes.authoredFields();
            if (!fields.isEmpty() || before == null) {
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(data, fields, eventCtx));
            }
        }
        if (before != null && head != null && !head.equals(before)) {
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestSynchronized(
                    data, eventCtx.withSourceKey(ScmEventIdentity.push(mergeRequest.getId(), before, head))));
        }
        if (attrs.draft() != null && changes != null && changes.changedDraft(attrs.draft())) {
            var dated = eventCtx.withSourceKey(ScmEventIdentity.transition(
                    mergeRequest.getId(), attrs.draft() ? "draft" : "ready", mergeRequest.getUpdatedAt()));
            eventPublisher.publishEvent(
                    attrs.draft()
                            ? new ScmDomainEvent.PullRequestDrafted(data, dated)
                            : new ScmDomainEvent.PullRequestReady(data, dated));
        }
    }

    @Transactional
    @Nullable
    public MergeRequest processClosed(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        MergeRequest mergeRequest = processed.mergeRequest();
        recordCloser(event, mergeRequest, context);
        // A sync that stored this close first recorded it under the same identity, so this adds nothing then.
        if (!processed.silent() && mergeRequest.getState() == MergeRequest.State.CLOSED) {
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestClosed(
                    GitLabPayloads.pullRequest(mergeRequest), false, context.event()));
            log.debug("Closed merge request: mergeRequestId={}", mergeRequest.getId());
        }
        return mergeRequest;
    }

    /** The user of a close webhook closed the merge request. No GitLab sync read names them. */
    private void recordCloser(GitLabMergeRequestEventDTO event, MergeRequest mergeRequest, ProcessingContext context) {
        var attrs = event.objectAttributes();
        if (attrs == null || attrs.isSystemInitiated() || event.user() == null) return;
        Instant at = parseGitLabTimestamp(attrs.closedAt());
        Instant stored = mergeRequest.getClosedAt();
        if (at == null
                || stored == null
                || mergeRequest.getState() != MergeRequest.State.CLOSED
                || !at.truncatedTo(ChronoUnit.SECONDS).equals(stored.truncatedTo(ChronoUnit.SECONDS))) return;
        ProviderUser by = findOrCreateUser(event.user(), context.serverId());
        if (by != null) mergeRequest.setClosedBy(by);
    }

    @Transactional
    @Nullable
    public MergeRequest processReopened(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        MergeRequest mergeRequest = processed.mergeRequest();
        if (!processed.silent() && mergeRequest.getState() == MergeRequest.State.OPENED) {
            var attrs = event.objectAttributes();
            Instant reopenedAt = attrs == null ? null : parseGitLabTimestamp(attrs.updatedAt());
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestReopened(
                    GitLabPayloads.pullRequest(mergeRequest),
                    context.event()
                            .withSourceKey(ScmEventIdentity.transition(mergeRequest.getId(), "reopened", reopenedAt))));
            log.debug("Reopened merge request: mergeRequestId={}", mergeRequest.getId());
        }
        return mergeRequest;
    }

    /**
     * Process a merged event: stores the merge and announces the close. The merge is offered for review by
     * {@link #offerMerge}, after the read that follows the webhook.
     */
    @Transactional
    @Nullable
    public MergeRequest processMerged(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        MergeRequest mergeRequest = processed.mergeRequest();
        MergeRequest.State before = processed.before();
        // Merge admission waits for the follow-up read to identify the merger.
        if (!processed.silent()
                && mergeRequest.isMerged()
                && before != MergeRequest.State.CLOSED
                && before != MergeRequest.State.MERGED) {
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestClosed(
                    GitLabPayloads.pullRequest(mergeRequest), true, context.event()));
            log.debug("Merged merge request: mergeRequestId={}", mergeRequest.getId());
        }
        return mergeRequest;
    }

    /**
     * Offers the merge of merge request {@code iid} for review, as a merge webhook received in {@code context} reported
     * it: after the webhook was stored and the read after it recorded what it could, successful or not, in the caller's
     * transaction under the delivery's still-active route. The merge request is read with its row locked and offered
     * only while it is stored as merged, also when a sync stored it so first. That sync recorded the merge under the
     * same identity, so this offer then adds no second event, and neither does a redelivery. A merger still unknown
     * then holds the review pending rather than running it without them.
     *
     * @return whether the merge was offered
     */
    @Transactional
    public boolean offerMerge(Project project, int iid, ProcessingContext context) {
        MergeRequest mergeRequest = mergeRequests.lock(project.getId(), iid).orElse(null);
        if (mergeRequest == null || !mergeRequest.isMerged()) return false;
        eventPublisher.publishEvent(
                new ScmDomainEvent.PullRequestMerged(GitLabPayloads.pullRequest(mergeRequest), context.event()));
        return true;
    }

    /**
     * Approval webhooks refresh readiness; only the native approval snapshot owns current membership and dates.
     * GitLab's asynchronous webhook worker reloads the current merge request, so its head is not the approved commit
     * (<a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v19.4.1-ee/app/workers/merge_requests/execute_approval_hooks_worker.rb">provider source</a>).
     */
    @Transactional
    @Nullable
    public MergeRequest processApproved(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        return refreshApprovals(event, context, "approval");
    }

    /** Forgets GitLab's stored answer on the approvals for a later read to settle. A webhook of {@code kind} records no review. */
    private @Nullable MergeRequest refreshApprovals(
            GitLabMergeRequestEventDTO event, ProcessingContext context, String kind) {
        Processed processed = processInternal(event, context);
        if (processed == null) return null;
        MergeRequest mergeRequest = processed.mergeRequest();
        if (!actsOnStoredHead(event, mergeRequest)) {
            log.debug("Skipped {} of another head than the stored one: mergeRequestId={}", kind, mergeRequest.getId());
            return mergeRequest;
        }
        if (!mergeRequest.takesReviewSnapshotAt(context.observedAt())) {
            log.debug("Skipped {} older than the stored reviews: mergeRequestId={}", kind, mergeRequest.getId());
            return mergeRequest;
        }
        readiness.forgetReviewReadiness(mergeRequest);
        log.debug("Approvals to read again after {}: mergeRequestId={}", kind, mergeRequest.getId());
        return store(mergeRequest);
    }

    /**
     * Whether one person's approval act, or GitLab's reset, in {@code event} is about the merge request as stored now:
     * the version it describes, GitLab's {@code updated_at}, is not older than the stored one, and the head it names is
     * the stored head. A webhook delayed past a later event still arrives after it, so when it came says nothing about
     * either: a stored newer version was written by an event whose readiness read, or by a sync, that read the approvals
     * after this act, and an act on another head is not about this one. A version equal to the stored one applies. A
     * webhook whose version cannot be read does not apply over a stored one; one that names no head is judged by its
     * version alone. {@link #processInternal} returning the stored merge request says neither: it returns it for an
     * older event too.
     */
    private static boolean actsOnStoredHead(GitLabMergeRequestEventDTO event, MergeRequest mergeRequest) {
        var attrs = event.objectAttributes();
        if (attrs == null) return false;
        Instant eventUpdatedAt = parseGitLabTimestamp(attrs.updatedAt());
        Instant storedUpdatedAt = mergeRequest.getUpdatedAt();
        if (storedUpdatedAt != null && (eventUpdatedAt == null || eventUpdatedAt.isBefore(storedUpdatedAt))) {
            return false;
        }
        var lastCommit = attrs.lastCommit();
        return lastCommit == null
                || lastCommit.id().isBlank()
                || lastCommit.id().equals(mergeRequest.getHeadSha());
    }

    /**
     * Withdrawal and reset webhooks refresh readiness through the same native snapshot as approval webhooks.
     * A reset's actor is the pusher, and delayed withdrawal may follow a new approval; neither identifies
     * whose approvals still stand.
     */
    @Transactional
    @Nullable
    public MergeRequest processUnapproved(GitLabMergeRequestEventDTO event, ProcessingContext context) {
        var attrs = event.objectAttributes();
        return refreshApprovals(
                event,
                context,
                attrs != null && attrs.isSystemInitiated()
                        ? "approval reset " + sanitizeForLog(attrs.systemAction())
                        : "unapproval");
    }

    /**
     * Process a GitLab merge request from GraphQL sync.
     *
     * @param context the sync of {@code context.project()}, observed when it asked for the page the merge request came
     *     from
     */
    @Transactional
    public GitLabItemWrite<MergeRequest> processFromSync(SyncMergeRequestData data, ProcessingContext context) {
        Project project = context.project();
        if (data.globalId() == null || data.iid() == null || data.title() == null || data.state() == null) {
            log.warn("Skipped merge request processing: reason=missingRequiredData");
            return new GitLabItemWrite.Skipped<>();
        }
        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractNumericId(data.globalId());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped MR processing: reason=invalidGlobalId, gid={}", data.globalId());
            return new GitLabItemWrite.Skipped<>();
        }
        int iid;
        try {
            iid = Integer.parseInt(data.iid());
        } catch (NumberFormatException e) {
            log.warn("Skipped MR processing: reason=invalidIid, iid={}", data.iid());
            return new GitLabItemWrite.Skipped<>();
        }
        long serverId = project.getServerId();
        long projectId = project.getId();
        if (deletedItems.contains(projectId, GitLabDeletedItem.Kind.MERGE_REQUEST, nativeId)) {
            log.debug("Skipped MR processing: reason=deletedOnGitLab, iid={}", data.iid());
            return new GitLabItemWrite.Skipped<>();
        }

        // Locked before the users below, in the order the webhook path takes the same locks.
        Claim claim = claim(project, iid, nativeId);
        MergeRequest stored = claim.row();
        if (stored == null) return new GitLabItemWrite.Skipped<>();
        // Identity before version: a read of another merge request is never compared with this one, nor fills its
        // facts.
        if (identity.refuses(
                GitLabItemIdentity.Path.MERGE_REQUEST_SYNC, projectId, iid, stored.getNativeId(), nativeId)) {
            return new GitLabItemWrite.HeldByAnother<>();
        }
        boolean isNew = claim.created();
        // A row that was only named, or that an upgrade left without its words, takes the whole read and reports
        // nothing.
        boolean filling = !isNew && stored.getTitle() == null;
        boolean known = !isNew && !filling;
        Instant fetchedUpdatedAt = parseGitLabTimestamp(data.updatedAt());
        if (known && fetchedUpdatedAt == null) {
            // A page that did not capture the version cannot be ordered against the stored merge request.
            log.debug("Skipped merge request read without its version: iid={}", data.iid());
            return new GitLabItemWrite.Stored<>(stored);
        }
        // A page that describes an older version than the one stored changes nothing: a later
        // webhook or read stored it, and the page's head, checks and approvals would take it back.
        if (stored.getUpdatedAt() != null
                && fetchedUpdatedAt != null
                && fetchedUpdatedAt.isBefore(stored.getUpdatedAt())) {
            fillFromOlderRead(stored, nativeId, fetchedUpdatedAt, data, context);
            log.debug(
                    "Skipped merge request older than the stored one: iid={}, storedUpdatedAt={}, readUpdatedAt={}",
                    data.iid(),
                    stored.getUpdatedAt(),
                    fetchedUpdatedAt);
            return new GitLabItemWrite.Stored<>(stored);
        }
        Instant lastWriteAt = stored.getLastSyncAt();
        Instant reviewsObservedAt = stored.getReviewersObservedAt();
        if (reviewsObservedAt != null && (lastWriteAt == null || reviewsObservedAt.isAfter(lastWriteAt))) {
            lastWriteAt = reviewsObservedAt;
        }
        MergeRequest.State state = MergeRequest.State.of(data.state());
        boolean sameVersion = known
                && ProviderStateVersion.refuses(
                        fetchedUpdatedAt, stored.getUpdatedAt(), true, context.observedAt(), lastWriteAt);
        if (sameVersion
                && (!Objects.equals(data.diffHeadSha(), stored.getHeadSha())
                        || state != stored.getState()
                        || (data.draft() != null
                                && stored.getDraft() != null
                                && !Objects.equals(data.draft(), stored.getDraft())))) {
            return new GitLabItemWrite.Stored<>(stored);
        }
        MergeRequestBefore before = known ? MergeRequestBefore.of(stored) : null;
        String previousTitle = stored.getTitle();
        String previousDescription = stored.getDescription();
        String previousHead = known ? stored.getHeadSha() : null;

        ProviderUser author = findOrCreateAuthor(
                new GitLabUserLookup(
                        data.authorGlobalId(),
                        data.authorUsername(),
                        data.authorName(),
                        data.authorAvatarUrl(),
                        data.authorWebUrl(),
                        data.authorPublicEmail(),
                        data.authorBot()),
                serverId);
        ProviderUser mergeUser = findOrCreateUser(mergeUser(data), serverId);
        // The people of the merge request get their rows now, so that a later note or approval finds them.
        if (data.syncParticipants() != null) {
            for (GitLabUserLookup participant : data.syncParticipants()) findOrCreateUser(participant, serverId);
        }

        boolean settling = isSettling(data.detailedMergeStatus());
        // GitLab gives no closedAt for a merged merge request. The merge closed it.
        Instant mergedAt = parseGitLabTimestamp(data.mergedAt());
        Instant closedAt = parseGitLabTimestamp(data.closedAt());
        if (closedAt == null && state == MergeRequest.State.MERGED) closedAt = mergedAt;
        MergeRequest mergeRequest = stored;
        if (!sameVersion) {
            var result = writer.write(
                    stored,
                    new MergeRequestWriter.Change(
                            project,
                            nativeId,
                            iid,
                            data.title(),
                            data.description(),
                            state,
                            data.webUrl(),
                            parseGitLabTimestamp(data.createdAt()),
                            fetchedUpdatedAt,
                            closedAt,
                            author,
                            milestones.findOrCreate(data.milestone(), project),
                            data.draft(),
                            mergedAt,
                            mergeUser,
                            data.mergeCommitSha(),
                            data.sourceBranch(),
                            data.targetBranch(),
                            data.diffHeadSha(),
                            new MergeRequestWriter.Counts(
                                    data.commentsCount(),
                                    data.commitCount(),
                                    data.additions(),
                                    data.deletions(),
                                    data.fileCount()),
                            Instant.now()));
            if (!result.applied()) return new GitLabItemWrite.Stored<>(stored);
            mergeRequest = result.stored();
        }

        // What belongs to a head is stored only when this read captured the head that it describes.
        boolean headCaptured = fetchedUpdatedAt != null
                && data.diffHeadSha() != null
                && !data.diffHeadSha().isBlank();
        boolean headMoved = headCaptured && previousHead != null && !previousHead.equals(mergeRequest.getHeadSha());
        boolean reviewsCurrent = headCaptured && mergeRequest.takesReviewSnapshotAt(context.observedAt());
        if (reviewsCurrent) {
            recordReviewSnapshot(
                    mergeRequest, settling ? null : data.approved(), data.syncApprovers(), data.detailedMergeStatus());
            // Only the accepted read may store its pair of base and head. An older page cannot replace it.
            // The writer clears the base when the head or the target changes.
            String head = mergeRequest.getHeadSha();
            if (data.baseSha() != null && head != null && head.equals(data.diffHeadSha()))
                mergeRequest.setBaseSha(data.baseSha());
        } else if (headMoved) {
            forgetReadiness(mergeRequest);
        }
        if (!sameVersion) {
            labels.replace(mergeRequest.getLabels(), data.syncLabels(), project);
            updateSyncAssignees(data.syncAssignees(), mergeRequest.getAssignees(), serverId);
        }
        boolean reviewersWhole = readiness.updateSyncReviewers(data.syncReviewers(), mergeRequest, context);
        if (headCaptured || data.headPipeline().kind() == GitLabHeadPipeline.Kind.REPORTED) {
            data.headPipeline().observeOn(mergeRequest, context.observedAt());
        }
        mergeRequest = store(mergeRequest);
        boolean closingIssuesChanged = data.closingIssues() != null
                && closes(context.workspaceId(), project, mergeRequest, data.closingIssues());

        // Approvers that GitLab still computes again after a push are not a settled list.
        if (reviewsCurrent && !settling) {
            boolean approvalsWhole = readiness.reconcileApprovals(
                    data.syncApprovers(), mergeRequest, filling ? null : context, data.approvalRows());
            mergeRequest.setReviewsReadWhole(reviewersWhole && approvalsWhole);
        }
        if (filling) return new GitLabItemWrite.Stored<>(mergeRequest);
        var payload = GitLabPayloads.pullRequest(mergeRequest);
        var eventCtx = context.event();
        if (before == null) {
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestCreated(payload, eventCtx));
            // A merge request that the sync first sees closed or merged also reports that.
            if (mergeRequest.isMerged()) {
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestClosed(payload, true, eventCtx));
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestMerged(payload, eventCtx));
            } else if (state == MergeRequest.State.CLOSED) {
                eventPublisher.publishEvent(new ScmDomainEvent.PullRequestClosed(payload, false, eventCtx));
            }
            log.debug("Created merge request from sync: nativeId={}, iid={}", nativeId, data.iid());
        } else {
            // A merged merge request has no later webhook for a change of its head or of what it closes. The sync
            // records them.
            Set<String> changedFields = authoredChanges(previousTitle, previousDescription, mergeRequest);
            if (headMoved) changedFields.add("headRefOid");
            if (closingIssuesChanged) {
                changedFields.add("relationships");
                changedFields.add(ScmItemEvents.CLOSING_ISSUES_FIELD);
            }
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(payload, changedFields, eventCtx));
            before.eventsUntil(mergeRequest, eventCtx).forEach(eventPublisher::publishEvent);
            log.debug("Updated merge request from sync: nativeId={}, iid={}", nativeId, data.iid());
        }
        return new GitLabItemWrite.Stored<>(mergeRequest);
    }

    /** An older read can still fill what the stored merge request does not know (see {@link GitLabMergeRequestReadiness#mergeMismatch}). */
    private void fillFromOlderRead(
            MergeRequest stored,
            long nativeId,
            Instant fetchedUpdatedAt,
            SyncMergeRequestData data,
            ProcessingContext context) {
        boolean changed = false;
        if (data.diffHeadSha() != null && data.baseSha() != null)
            changed = readiness.fillMissingDiffBase(
                    stored,
                    nativeId,
                    data.state(),
                    fetchedUpdatedAt,
                    new GitLabMergeRequestReadinessReader.DiffRefs(
                            data.diffHeadSha(), data.baseSha(), data.targetBranch()),
                    context);
        if (mergeMismatch(stored, nativeId, data.state(), data.diffHeadSha(), data.mergeCommitSha()) == null) {
            changed |= readiness.fillUnknownMerge(
                    stored,
                    data.mergeUserGlobalId() == null ? null : mergeUser(data),
                    parseGitLabTimestamp(data.mergedAt()),
                    data.mergeCommitSha());
            if (!isSettling(data.detailedMergeStatus()))
                changed |= readiness.recoverStandingApprovalDates(
                        stored, data.diffHeadSha(), data.syncApprovers(), data.approvalRows(), context.observedAt());
        }
        if (changed) store(stored);
    }

    private static GitLabUserLookup mergeUser(SyncMergeRequestData data) {
        return new GitLabUserLookup(
                data.mergeUserGlobalId(),
                data.mergeUserUsername(),
                data.mergeUserName(),
                data.mergeUserAvatarUrl(),
                data.mergeUserWebUrl(),
                data.mergeUserPublicEmail(),
                data.mergeUserBot());
    }

    @Nullable
    private ProviderUser resolveWebhookMergeUser(GitLabMergeRequestEventDTO event, long serverId) {
        var attrs = event.objectAttributes();
        if (attrs == null) return null;
        Long mergeUserId = attrs.mergeUserId();
        if (mergeUserId == null) return null;
        if (event.user() != null && mergeUserId.equals(event.user().id())) {
            return findOrCreateUser(event.user(), serverId);
        }
        return userRepository.findByNativeIdAndServerId(mergeUserId, serverId).orElse(null);
    }

    /**
     * The authored fields that this write changed, read off the stored row before and after it. GitLab's own
     * {@code changes} object is not used: it may be empty, and a sync carries none at all.
     */
    private static Set<String> authoredChanges(
            @Nullable String previousTitle, @Nullable String previousDescription, MergeRequest mergeRequest) {
        Set<String> changed = new HashSet<>();
        if (!Objects.equals(previousTitle, mergeRequest.getTitle())) changed.add("title");
        if (!Objects.equals(previousDescription, mergeRequest.getDescription())) changed.add("body");
        return changed;
    }

    /** The payload's reviewer list, dated by when Hephaestus received the webhook. */
    private boolean updateRequestedReviewers(
            List<GitLabMergeRequestReviewerDTO> reviewerDtos, MergeRequest mergeRequest, ProcessingContext context) {
        Map<ProviderUser, @Nullable String> listed = new LinkedHashMap<>();
        var states = new ArrayList<@Nullable String>();
        for (var dto : reviewerDtos) {
            states.add(dto.state());
            // An erased person is asked for no review again (#6188).
            if (gitLabUserService.erased(context.serverId(), dto.id())) continue;
            ProviderUser user = findOrCreateUser(dto.user(), context.serverId());
            if (user != null) listed.put(user, dto.state());
        }
        return readiness.replaceReviewers(mergeRequest, listed, states, context.observedAt());
    }
}
