package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.metrics.ReviewRefusalRecorder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventView.Stop;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredSources;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
public class ScmItemEventRecorder {
    private final ItemIndexService writer;
    private final ScmWorkItemIndex work;
    private final ItemImports imports;
    private static final List<String> CHANGES = List.of(ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST);
    private static final List<String> ISSUES = List.of(ItemKind.GITHUB_ISSUE, ItemKind.GITLAB_WORK_ITEM);
    private static final List<String> REVIEWS = List.of(ItemKind.GITHUB_PULL_REQUEST_REVIEW);
    private final ScmItemService items;
    private final ScmRetainedOccasionEvidence occasionEvidence;
    private final ScmRepositoryAccess access;
    private final StoredWorkReader stored;
    private final ScmItemQueryRepository indexed;
    private final MeterRegistry meters;
    private final IssueEvidenceVersion issueVersions;
    private final ItemEventService events;
    private final ItemEventRepository ledger;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPullRequest(ScmDomainEvent.PullRequestEvent event) {
        var audience = audience(event.pullRequest().repository().id());
        pinUnresolved(audience, event.pullRequest().id());
        ItemEventName name = switch (event) {
            case ScmDomainEvent.PullRequestCreated ignored -> ScmItemEvents.PULL_REQUEST_OPENED;
            case ScmDomainEvent.PullRequestReady ignored -> ScmItemEvents.PULL_REQUEST_READY;
            case ScmDomainEvent.PullRequestSynchronized ignored -> ScmItemEvents.PULL_REQUEST_SYNCHRONIZED;
            case ScmDomainEvent.PullRequestChecksCompleted ignored -> ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED;
            case ScmDomainEvent.PullRequestMerged ignored -> ScmItemEvents.PULL_REQUEST_MERGED;
            case ScmDomainEvent.PullRequestClosed closed ->
                closed.wasMerged() ? null : ScmItemEvents.PULL_REQUEST_CLOSED;
            case ScmDomainEvent.PullRequestUpdated updated ->
                Collections.disjoint(updated.changedFields(), ScmItemEvents.LINKED_PULL_REQUEST_MATERIAL_FIELDS)
                        ? null
                        : ScmItemEvents.PULL_REQUEST_EDITED;
            default -> null;
        };
        if (name != null)
            record(
                    audience,
                    event.pullRequest().id(),
                    ScmItemEvents.PULL_REQUEST,
                    null,
                    name,
                    event,
                    actedAt(event),
                    false);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onIssue(ScmDomainEvent.IssueEvent event) {
        if (event instanceof ScmDomainEvent.IssueDeleted) return;
        var issue = Objects.requireNonNull(event.issue());
        ItemEventName name = switch (event) {
            case ScmDomainEvent.IssueCreated ignored -> ScmItemEvents.ISSUE_OPENED;
            case ScmDomainEvent.IssueClosed ignored -> ScmItemEvents.ISSUE_CLOSED;
            case ScmDomainEvent.IssueUpdated updated ->
                Collections.disjoint(updated.changedFields(), ScmItemEvents.REVIEWABLE_ISSUE_FIELDS)
                        ? null
                        : ScmItemEvents.ISSUE_UPDATED;
            case ScmDomainEvent.IssueReopened ignored -> ScmItemEvents.ISSUE_UPDATED;
            case ScmDomainEvent.IssueDeleted ignored -> null;
        };
        boolean linkedChange = event instanceof ScmDomainEvent.IssueUpdated update
                && !Collections.disjoint(update.changedFields(), ScmItemEvents.LINKED_ISSUE_MATERIAL_FIELDS);
        if (name == null && !linkedChange) return;
        var audience = audience(issue.repository().id());
        if (name != null) record(audience, issue.id(), ScmItemEvents.ISSUE, null, name, event, actedAt(event), false);
        if (event instanceof ScmDomainEvent.IssueClosed
                || event instanceof ScmDomainEvent.IssueReopened
                || (event instanceof ScmDomainEvent.IssueUpdated updated
                        && updated.changedFields().contains("state"))) {
            var parent = stored.issue(issue.id())
                    .map(StoredIssue::parentId)
                    .flatMap(stored::issue)
                    .map(StoredIssue::work)
                    .orElse(null);
            if (parent != null)
                record(
                        audience(parent.repository().id()),
                        parent.id(),
                        ScmItemEvents.ISSUE,
                        null,
                        ScmItemEvents.ISSUE_UPDATED,
                        event,
                        actedAt(event),
                        false);
        }
        if (!linkedChange) return;
        var closing = closing(issue.id());
        for (var source : audience.imports()) {
            long workspace = source.workspaceId();
            for (var parent : closing) {
                if (!stored.monitors(workspace, source.connectionId(), parent.repositoryId(), false)) continue;
                // A workspace that monitors only the pull request cannot receive the linked issue's update.
                var holder = claim(parent.repositoryId());
                var target = new Audience(
                        holder,
                        stored.claimReaders(holder, workspace).stream()
                                .filter(source::equals)
                                .toList());
                pinUnresolved(target, parent.id());
                record(
                        target,
                        parent.id(),
                        ScmItemEvents.PULL_REQUEST,
                        null,
                        ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED,
                        event,
                        actedAt(event),
                        false);
            }
        }
    }

    /** The changes that close the issue when their tool merges them. */
    private List<StoredSource> closing(long issueId) {
        var changes = stored.closings(List.of(issueId)).stream()
                .map(ToolStoredSources.Closing::changeId)
                .toList();
        return stored.sources(changes).stream()
                .filter(change -> change.kind().equals(ScmItemEvents.PULL_REQUEST) && !change.deleted())
                .sorted(Comparator.comparingLong(StoredSource::repositoryId).thenComparingLong(StoredSource::id))
                .toList();
    }

    // The publisher still holds the mirror until synchronous consumers capture its final version.
    @EventListener
    @Transactional
    public void onDeleted(ScmDomainEvent.IssueDeleted event) {
        var version = issueVersions.of(event.issueId());
        for (var item : indexed.selected(ISSUES, new Long[] {event.issueId()})) {
            if (imports.withdraw(item.source(), item.itemId())) {
                writer.record(new ItemEventInput(
                        item.workspaceId(),
                        item.itemId(),
                        new ItemEventName(item.kind() + ".deleted"),
                        version.value(),
                        event.context().occurredAt(),
                        event.context().isWebhook() ? FoundBy.WEBHOOK : FoundBy.SYNC,
                        event.context().actorUserId(),
                        null));
            }
        }
    }

    /** Only an issue has an event for its deletion. The items of the reviews go with {@link #onReviewDeleted}. */
    @EventListener
    @Transactional
    public void onPullRequestDeleted(ScmDomainEvent.PullRequestDeleted event) {
        for (var item : indexed.selected(CHANGES, new Long[] {event.pullRequestId()})) {
            imports.withdraw(item.source(), item.itemId());
        }
    }

    /** A review that the mirror removed is no item in any workspace, as an issue that its provider deleted is not. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewDeleted(ScmDomainEvent.ReviewDeleted event) {
        for (var item : indexed.selected(REVIEWS, new Long[] {event.reviewId()})) {
            imports.withdraw(item.source(), item.itemId());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewSubmitted(ScmDomainEvent.ReviewSubmitted event) {
        var review = event.review();
        if (review.repositoryId() != null)
            record(
                    audience(review.repositoryId()),
                    review.id(),
                    ScmItemEvents.PULL_REQUEST_REVIEW,
                    review.pullRequestId(),
                    ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED,
                    event,
                    review.submittedAt(),
                    event.repeated());
    }

    private record Audience(StoredRepository repository, List<ToolStoredRepositories.Reader> imports) {}

    private StoredRepository claim(long repositoryId) {
        stored.claimForIndex(repositoryId);
        return access.require(repositoryId);
    }

    private Audience audience(long repositoryId) {
        var repository = claim(repositoryId);
        return new Audience(repository, stored.claimReaders(repository, null));
    }

    private void record(
            Audience audience,
            long sourceId,
            ItemKind kind,
            @Nullable Long parentSourceId,
            ItemEventName name,
            ScmDomainEvent.ContextualEvent event,
            @Nullable Instant actedAt,
            boolean repeated) {
        EventContext context = event.context();
        String sourceKey = ScmEventIdentity.of(event);
        var repository = audience.repository();
        if (audience.imports().isEmpty()) return;
        var provider = access.provider(repository);
        var recorded = new HashSet<Long>();
        for (var source : audience.imports()) {
            long workspace = source.workspaceId();
            ScmWorkItemIndex.Selection selection;
            try {
                selection = work.select(workspace, source.connectionId(), repository, provider);
            } catch (ItemCaptureException denied) {
                if (denied.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) continue;
                throw denied;
            }
            long parent = selection.root().itemId();
            if (parentSourceId != null) {
                var change = work.select(selection, parentSourceId, CHANGES, parent);
                if (change.isEmpty()) continue;
                parent = change.get().itemId();
            }
            var kinds = kind.equals(ScmItemEvents.ISSUE) ? ISSUES : parentSourceId == null ? CHANGES : REVIEWS;
            var selected = work.select(selection, sourceId, kinds, parent);
            if (selected.isEmpty()) continue;
            var item = selected.get();
            if (!writer.lock(workspace, item.itemId()).equals(item) || !recorded.add(workspace)) continue;
            var occurrence = new ItemEventName(
                    item.kind().value() + name.value().substring(name.value().lastIndexOf('.')));
            boolean withheldOpening = false;
            // An item opens once, even if a later delivery sees another version or the first record has no key.
            if (name.equals(ScmItemEvents.PULL_REQUEST_OPENED) || name.equals(ScmItemEvents.ISSUE_OPENED)) {
                Boolean opened = ledger.hasOpeningRecord(workspace, item.itemId(), occurrence.value());
                if (Boolean.TRUE.equals(opened)) continue;
                withheldOpening = Boolean.FALSE.equals(opened);
            } else if (ScmEventIdentity.covers(
                    ledger.findNewestSourceKey(workspace, item.itemId(), occurrence.value()), event)) {
                continue;
            }
            ItemVersion version;
            FoundBy foundBy = context.isWebhook() ? FoundBy.WEBHOOK : FoundBy.SYNC;
            // The inbox knows how late the event is that a webhook reports. For any other, the time of the act at the
            // provider says it.
            var providerTime = context.isReported() ? null : new ItemEventInput.ProviderTime(actedAt);
            if (repeated) {
                // The event of the first report can be past its retention, or older than the workspace's monitor.
                events.recordWithheld(
                        item, occurrence, context.occurredAt(), foundBy, context.actorUserId(), sourceKey);
                continue;
            }
            try {
                version = items.pin(item, null).version();
            } catch (ItemCaptureException unavailable) {
                if (unavailable.code() != ItemCaptureCode.VERSION_UNAVAILABLE
                        && unavailable.code() != ItemCaptureCode.SOURCE_NOT_READY) throw unavailable;
                var fence = fence(item);
                if (unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY || fence == null)
                    ReviewRefusalRecorder.record(
                            meters, "submission", unavailable.code().name());
                if (fence == null) {
                    if (withheldOpening) continue;
                    // A later read cannot prove it describes the original work without a fence.
                    events.recordWithheld(
                            item, occurrence, context.occurredAt(), foundBy, context.actorUserId(), sourceKey);
                    continue;
                }
                // The fence lets the occasion wait for a version without losing the record of its original work.
                writer.record(new ItemEventInput(
                        workspace,
                        item.itemId(),
                        occurrence,
                        null,
                        fence,
                        context.occurredAt(),
                        foundBy,
                        context.actorUserId(),
                        null,
                        items.retain(item, null, foundBy),
                        sourceKey,
                        providerTime));
                continue;
            }
            // The occasion keeps the work as this transaction stores it, before its review is admitted later.
            writer.record(new ItemEventInput(
                    workspace,
                    item.itemId(),
                    occurrence,
                    version.value(),
                    null,
                    context.occurredAt(),
                    foundBy,
                    context.actorUserId(),
                    null,
                    items.retain(item, version, foundBy),
                    sourceKey,
                    providerTime));
        }
    }

    /**
     * When the act happened, as the provider dates it. A push, an edit and a leave of the draft state have no date of
     * their own in a page of a sync, so they take the last update of the work.
     */
    private static @Nullable Instant actedAt(ScmDomainEvent.PullRequestEvent event) {
        var pull = event.pullRequest();
        return switch (event) {
            case ScmDomainEvent.PullRequestCreated ignored -> pull.createdAt();
            case ScmDomainEvent.PullRequestClosed ignored -> pull.closedAt();
            case ScmDomainEvent.PullRequestMerged ignored -> pull.mergedAt();
            case ScmDomainEvent.PullRequestChecksCompleted checks -> checks.finishedAt();
            default -> pull.updatedAt();
        };
    }

    private static @Nullable Instant actedAt(ScmDomainEvent.IssueEvent event) {
        var issue = Objects.requireNonNull(event.issue());
        return switch (event) {
            case ScmDomainEvent.IssueCreated ignored -> issue.createdAt();
            case ScmDomainEvent.IssueClosed ignored -> issue.closedAt();
            case ScmDomainEvent.IssueUpdated updated -> updated.actedAt();
            default -> issue.updatedAt();
        };
    }

    /**
     * Pins the occasions this pull request recorded before its version was known, once the mirror can prove one. The
     * fence and the version are read in this transaction under the item lock, so an equal fence means the version
     * differs from the occasion's only by the base. An occasion whose fence changed is withheld: the change is its own
     * occasion, and the old one is never pinned to later work.
     */
    private void pinUnresolved(Audience audience, long pullRequestId) {
        for (var source : audience.imports()) {
            long workspace = source.workspaceId();
            var item = indexed.work(workspace, source.connectionId(), CHANGES, pullRequestId)
                    .map(ScmItemQueryRepository.Selection::item)
                    .orElse(null);
            if (item == null || events.unresolved(workspace, item.itemId()).isEmpty()) continue;
            writer.lock(workspace, item.itemId());
            String fence;
            ItemVersion version = null;
            try {
                fence = items.pendingFence(item).orElseThrow();
                version = items.pin(item, null).version();
            } catch (ItemCaptureException unavailable) {
                if (unavailable.code() == ItemCaptureCode.ITEM_REMOVED) {
                    for (var event : events.unresolved(workspace, item.itemId())) {
                        events.stop(workspace, item.itemId(), event, Stop.REMOVED);
                    }
                    continue;
                }
                if (unavailable.code() != ItemCaptureCode.VERSION_UNAVAILABLE
                        && unavailable.code() != ItemCaptureCode.SOURCE_NOT_READY
                        && unavailable.code() != ItemCaptureCode.ITEM_NOT_VISIBLE) throw unavailable;
                fence = fence(item);
                if (fence == null) continue;
            }
            for (var event : events.unresolved(workspace, item.itemId())) {
                if (!event.pendingFence().equals(fence))
                    events.stop(workspace, item.itemId(), event, Stop.VERSION_MOVED);
                else if (version != null) {
                    String completed;
                    try {
                        completed = occasionEvidence.complete(events.pendingEvidence(workspace, event.id()), version);
                    } catch (ItemCaptureException invalid) {
                        // A record of a newer schema comes from a newer server. It stays pending for a later pass,
                        // which its pending deadline bounds, and never rolls back the sync that reached it.
                        if (invalid.code() == ItemCaptureCode.CAPTURE_FAILED) {
                            log.warn(
                                    "Pending occasion evidence stays pending: workspaceId={}, itemId={}, eventId={},"
                                            + " reason={}",
                                    workspace,
                                    item.itemId(),
                                    event.id(),
                                    invalid.code());
                            continue;
                        }
                        if (invalid.code() != ItemCaptureCode.STORED_RECORD_INVALID) throw invalid;
                        // A bad retained record is local to its occasion, not a failed shared provider read. Only a
                        // repair of the record helps, so an operator is told.
                        ReviewRefusalRecorder.record(
                                meters, "submission", invalid.code().name());
                        log.error(
                                "Pending occasion evidence could not be completed: workspaceId={}, itemId={},"
                                        + " eventId={}, reason={}",
                                workspace,
                                item.itemId(),
                                event.id(),
                                invalid.code());
                        continue;
                    }
                    // The equal fence proves the retained words, head and target unchanged; only the base is new. The
                    // state and roles stay those the occasion retained, also when they changed since.
                    events.pin(workspace, item.itemId(), event, version.value(), completed);
                }
            }
        }
    }

    /** The item's pending fence, or null while the source cannot compose one (no head stored, or not visible). */
    private @Nullable String fence(ItemRef item) {
        try {
            return items.pendingFence(item).orElse(null);
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() == ItemCaptureCode.VERSION_UNAVAILABLE
                    || unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY
                    || unavailable.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) return null;
            throw unavailable;
        }
    }
}
