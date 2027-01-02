package de.tum.cit.aet.hephaestus.context.sync.scm;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemImports;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations.Inventory;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkItemIndex {
    private final ItemImports imports;
    private final ItemText itemText;
    private final ItemRelations relations;
    private final ScmItemQueryRepository queries;
    private final ScmRepositoryAccess access;

    static final List<String> CHANGES = List.of(ItemKind.GITHUB_PULL_REQUEST, ItemKind.GITLAB_MERGE_REQUEST);
    static final List<String> ISSUES = List.of(ItemKind.GITHUB_ISSUE, ItemKind.GITLAB_WORK_ITEM);

    private final ItemIndexService index;
    private final StoredWorkReader stored;
    private final PendingChangeVersions pending;
    private final ApplicationEventPublisher publisher;
    private final ItemEventRepository ledger;
    private final ScmItemService versions;
    private final MeterRegistry meters;

    record Selection(
            WorkspaceConnectionRef source, ConnectionVersion version, StoredRepository repository, ItemRef root) {}

    Selection select(
            long workspace, long connectionId, StoredRepository repository, IdentityProviderLookup.Provider provider) {
        var connection = access.connection(workspace, connectionId, repository, provider);
        var source =
                new WorkspaceConnectionRef(connection.kind(), workspace, connection.providerAccountId(), connectionId);
        var fence = connection.fencingToken();
        var version = new ConnectionVersion(fence.lifecycleGeneration(), fence.credentialGeneration());
        var kind = new ItemKind(
                source.kind().equals(IntegrationKind.GITHUB) ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT);
        var root = imports.supply(source, version, kind, Long.toString(repository.nativeId()), null);
        return new Selection(source, version, repository, root);
    }

    /** The first read can bring the links before the opening event supplies the item. */
    public boolean closes(
            long workspace, long repositoryId, long changeId, Instant updatedAt, String place, List<Long> issueIds) {
        var selection = forWrite(workspace, repositoryId, WorkReadTarget.connectionId(workspace));
        if (selection == null) return false;
        long connection = selection.source().connectionId();
        long root = selection.root().itemId();
        var change = select(selection, changeId, CHANGES, root).orElseThrow();
        var targets = issueIds.stream()
                .sorted()
                .map(id -> select(selection, id, ISSUES, root).orElseThrow())
                .map(issue -> new ItemRelations.Target(item(issue), place))
                .toList();
        return relations.replace(workspace, connection, item(change).at(updatedAt.toString()), "closes", targets);
    }

    private @Nullable Selection forWrite(long workspace, long repositoryId, @Nullable Long connection) {
        var repository = access.claim(repositoryId);
        var readers = selectedReaders(repository, workspace, connection);
        if (readers.isEmpty()) return null;
        return select(workspace, readers.getFirst().connectionId(), repository, access.provider(repository));
    }

    public record IssueLink(
            long repositoryId, long id, @Nullable Instant updatedAt) {}

    private record SelectedIssue(long connection, Address address) {}

    private Optional<SelectedIssue> issueAddress(long workspace, @Nullable Long connection, IssueLink issue) {
        var updated = issue.updatedAt();
        if (updated == null) return Optional.empty();
        var selection = forWrite(workspace, issue.repositoryId(), connection);
        if (selection == null) return Optional.empty();
        return select(selection, issue.id(), ISSUES, selection.root().itemId())
                .map(item -> new SelectedIssue(
                        selection.source().connectionId(), item(item).at(updated.toString())));
    }

    public int dependencies(long workspace, IssueLink issue, Inventory side, List<IssueLink> peers) {
        var root = issueAddress(workspace, WorkReadTarget.connectionId(workspace), issue)
                .orElse(null);
        if (root == null) return 0;
        var addresses = peers.stream()
                .map(peer -> issueAddress(workspace, root.connection(), peer))
                .flatMap(Optional::stream)
                .map(SelectedIssue::address)
                .toList();
        return relations.replaceIssues(workspace, root.connection(), root.address(), side, addresses);
    }

    public void block(long workspace, IssueLink blocked, IssueLink blocker, boolean add) {
        var root = issueAddress(workspace, WorkReadTarget.connectionId(workspace), blocked)
                .orElse(null);
        if (root == null) return;
        issueAddress(workspace, root.connection(), blocker)
                .ifPresent(
                        peer -> relations.blocker(workspace, root.connection(), root.address(), peer.address(), add));
    }

    public void duplicate(long workspace, IssueLink issue, @Nullable IssueLink canonical) {
        var root = issueAddress(workspace, WorkReadTarget.connectionId(workspace), issue)
                .orElse(null);
        if (root == null) return;
        var target = Optional.ofNullable(canonical)
                .flatMap(peer -> issueAddress(workspace, root.connection(), peer))
                .map(SelectedIssue::address);
        if (canonical != null && target.isEmpty()) return;
        relations.replace(
                workspace,
                root.connection(),
                root.address(),
                "duplicate",
                target.stream()
                        .map(address ->
                                new ItemRelations.Target(Address.item(address.kind(), address.item()), "duplicateOf"))
                        .toList());
    }

    public record ParentChange(boolean changed, @Nullable Long previous) {
        private static final ParentChange UNCHANGED = new ParentChange(false, null);
    }

    /** A removal event names the old parent. It cannot remove a later move to a different parent. */
    public ParentChange parent(
            long workspace,
            long repositoryId,
            long childId,
            @Nullable Instant updatedAt,
            ScmItemQueryRepository.@Nullable Related parent,
            @Nullable Long removeOnly) {
        if (updatedAt == null) return ParentChange.UNCHANGED;
        var source = forWrite(workspace, repositoryId, WorkReadTarget.connectionId(workspace));
        if (source == null) return ParentChange.UNCHANGED;
        long connection = source.source().connectionId();
        var child = select(source, childId, ISSUES, source.root().itemId()).orElse(null);
        if (child == null) return ParentChange.UNCHANGED;
        var previous = queries.parentIssue(workspace, connection, childId)
                .map(ScmItemQueryRepository.Related::id)
                .orElse(null);
        if (removeOnly != null && !removeOnly.equals(previous)) return ParentChange.UNCHANGED;
        List<ItemRelations.Target> targets = List.of();
        if (parent != null) {
            var holder = repositoryId == parent.repositoryId()
                    ? source
                    : forWrite(workspace, parent.repositoryId(), connection);
            if (holder == null) return ParentChange.UNCHANGED;
            var target =
                    select(holder, parent.id(), ISSUES, holder.root().itemId()).orElse(null);
            if (target == null) return ParentChange.UNCHANGED;
            targets = List.of(new ItemRelations.Target(item(target), "parent"));
        }
        boolean changed =
                relations.replace(workspace, connection, item(child).at(updatedAt.toString()), "parent", targets);
        return new ParentChange(changed, previous);
    }

    /** The issues of this repository that have a parent now. Only these can lose one. */
    public Set<Long> withParent(long workspace, long repositoryId) {
        var source = forWrite(workspace, repositoryId, WorkReadTarget.connectionId(workspace));
        if (source == null) return Set.of();
        return queries.withParent(workspace, source.source().connectionId(), repositoryId, ISSUES);
    }

    public Optional<Long> parentId(long workspace, long repositoryId, long childId) {
        var source = forWrite(workspace, repositoryId, WorkReadTarget.connectionId(workspace));
        if (source == null) return Optional.empty();
        return queries.parentIssue(workspace, source.source().connectionId(), childId)
                .map(ScmItemQueryRepository.Related::id);
    }

    /** The provider states these relations about the item, not in one of its parts. */
    private static Address item(ItemRef item) {
        return Address.item(item.kind().value(), Long.toString(item.itemId()));
    }

    void reconcile(Selection selection) {
        var source = selection.source();
        int batch = 200;
        String kind = "";
        long id = 0;
        while (true) {
            var rows = queries.live(
                    source.workspaceId(),
                    source.connectionId(),
                    selection.root().itemId(),
                    kind,
                    id,
                    batch);
            for (var row : rows) supply(selection, row, selection.root().itemId());
            if (rows.size() < batch) return;
            kind = rows.getLast().kind();
            id = rows.getLast().id();
        }
    }

    Optional<ItemRef> select(Selection selection, long id, List<String> kinds, long parentItemId) {
        var source = selection.source();
        return queries.nativeWork(
                        source.workspaceId(),
                        source.connectionId(),
                        selection.root().itemId(),
                        id,
                        kinds)
                .map(row -> supply(selection, row, parentItemId));
    }

    private ItemRef supply(Selection selection, ScmItemQueryRepository.NativeWork row, long parentItemId) {
        var selected = imports.supply(
                selection.source(), selection.version(), new ItemKind(row.kind()), row.nativeId(), parentItemId);
        if (row.updated() != null && row.url() != null) {
            var links = ItemContent.urls(row.url());
            // The title is a field of the item. Its words are found with the words of the text.
            itemText.stored(
                    selected,
                    PartType.TEXT,
                    row.updated().toString(),
                    links,
                    Map.of(
                            "text",
                            Objects.requireNonNullElse(row.title(), "")
                                    + "\n\n"
                                    + Objects.requireNonNullElse(row.body(), "")));
        }
        return selected;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onPullRequest(ScmDomainEvent.PullRequestEvent event) {
        var audience = audience(event.pullRequest().repository().id(), event.context());
        pending.complete(audience.imports(), event.pullRequest().id());
        EventType name = switch (event) {
            case ScmDomainEvent.PullRequestCreated ignored -> EventType.OPENED;
            case ScmDomainEvent.PullRequestReady ignored -> EventType.READY_FOR_REVIEW;
            case ScmDomainEvent.PullRequestDrafted ignored -> EventType.RETURNED_TO_DRAFT;
            case ScmDomainEvent.PullRequestReopened ignored -> EventType.REOPENED;
            case ScmDomainEvent.PullRequestSynchronized ignored -> EventType.NEW_VERSION;
            case ScmDomainEvent.PullRequestChecksCompleted ignored -> EventType.CI_COMPLETED;
            case ScmDomainEvent.PullRequestMerged ignored -> EventType.MERGED;
            case ScmDomainEvent.PullRequestClosed closed -> closed.wasMerged() ? null : EventType.CLOSED;
            case ScmDomainEvent.PullRequestUpdated updated ->
                updated.changedFields().isEmpty()
                        ? EventType.UNKNOWN_CHANGE
                        : Collections.disjoint(
                                        updated.changedFields(), ScmItemEvents.LINKED_PULL_REQUEST_MATERIAL_FIELDS)
                                ? null
                                : EventType.EDITED;
            case ScmDomainEvent.PullRequestReviewRequested ignored -> EventType.REVIEW_REQUESTED;
            case ScmDomainEvent.PullRequestReviewRequestRemoved ignored -> EventType.REQUEST_REMOVED;
            default -> null;
        };
        if (name != null)
            publish(audience, event.pullRequest().id(), CHANGES, name, event, actedAt(event), ScmEventChanges::of);
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onIssue(ScmDomainEvent.IssueEvent event) {
        if (event instanceof ScmDomainEvent.IssueDeleted) return;
        var issue = Objects.requireNonNull(event.issue());
        EventType name = switch (event) {
            case ScmDomainEvent.IssueCreated ignored -> EventType.OPENED;
            case ScmDomainEvent.IssueClosed ignored -> EventType.CLOSED;
            case ScmDomainEvent.IssueUpdated updated ->
                !updated.changedFields().isEmpty()
                                && Collections.disjoint(updated.changedFields(), ScmItemEvents.REVIEWABLE_ISSUE_FIELDS)
                        ? null
                        : EventType.NEW_VERSION;
            case ScmDomainEvent.IssueReopened ignored -> EventType.NEW_VERSION;
            case ScmDomainEvent.IssueDeleted ignored -> null;
        };
        boolean stateChanged = event instanceof ScmDomainEvent.IssueClosed
                || event instanceof ScmDomainEvent.IssueReopened
                || (event instanceof ScmDomainEvent.IssueUpdated updated
                        && updated.changedFields().contains("state"));
        boolean wordsChanged = event instanceof ScmDomainEvent.IssueUpdated updated
                && !Collections.disjoint(updated.changedFields(), Set.of("title", "body"));
        if (name == null && !stateChanged) return;
        var audience = audience(issue.repository().id(), event.context());
        if (name != null) publish(audience, issue.id(), ISSUES, name, event, actedAt(event), ScmEventChanges::of);
        if (!stateChanged && !wordsChanged) return;
        for (var source : audience.imports()) {
            long workspace = source.workspaceId();
            // The version of a pull request includes the issues that it closes.
            for (var closer : queries.closingChanges(workspace, source.connectionId(), issue.id()))
                if (stored.claimReaders(access.claim(closer.repositoryId()), workspace)
                        .contains(source)) pending.complete(List.of(source), closer.id());
            if (!stateChanged) continue;
            queries.parentIssue(workspace, source.connectionId(), issue.id()).ifPresent(parent -> {
                var holder = access.claim(parent.repositoryId());
                if (stored.claimReaders(holder, workspace).contains(source))
                    publish(
                            new Audience(holder, List.of(source)),
                            parent.id(),
                            ISSUES,
                            EventType.NEW_VERSION,
                            event,
                            actedAt(event),
                            _ -> List.of());
            });
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReview(ScmDomainEvent.ReviewSubmitted event) {
        review(event.review(), EventType.REVIEW_SUBMITTED, event, event.review().submittedAt());
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onReviewDismissed(ScmDomainEvent.ReviewDismissed event) {
        review(event.review(), EventType.REVIEW_DISMISSED, event, event.review().updatedAt());
    }

    /**
     * A review is a part of its pull request. Two reviews of one commit are two events. A review by a bot starts
     * nothing, so Hephaestus does not answer itself.
     */
    private void review(
            ScmEventPayload.ReviewData review,
            EventType name,
            ScmDomainEvent.ContextualEvent event,
            @Nullable Instant actedAt) {
        if (review.submittedAt() == null
                || review.state() == StoredReview.State.PENDING
                || !review.humanAuthor()
                || review.repositoryId() == null) return;
        publish(
                audience(review.repositoryId(), event.context()),
                review.pullRequestId(),
                CHANGES,
                name,
                event,
                actedAt,
                _ -> List.of());
    }

    private record Audience(StoredRepository repository, List<ToolStoredRepositories.Reader> imports) {}

    private Audience audience(long repositoryId, EventContext event) {
        var repository = access.claim(repositoryId);
        var workspace = OrganizationJobs.currentWorkspace().orElse(null);
        if (workspace == null || (event.scopeId() != null && !workspace.equals(event.scopeId())))
            return new Audience(repository, List.of());
        return new Audience(repository, selectedReaders(repository, workspace, WorkReadTarget.connectionId(workspace)));
    }

    private List<ToolStoredRepositories.Reader> selectedReaders(
            StoredRepository repository, long workspace, @Nullable Long connection) {
        var readers = stored.claimReaders(repository, workspace).stream()
                .filter(reader -> connection == null || reader.connectionId() == connection)
                .toList();
        return readers.size() == 1 ? readers : List.of();
    }

    private void publish(
            Audience audience,
            long sourceId,
            List<String> kinds,
            EventType name,
            ScmDomainEvent.ContextualEvent event,
            @Nullable Instant actedAt,
            Function<ScmDomainEvent.ContextualEvent, List<ItemEventChange>> changes) {
        var repository = audience.repository();
        if (audience.imports().isEmpty()) return;
        var provider = access.provider(repository);
        var recorded = new HashSet<Long>();
        for (var source : audience.imports()) {
            long workspace = source.workspaceId();
            Selection selection;
            try {
                selection = select(workspace, source.connectionId(), repository, provider);
            } catch (ItemCaptureException denied) {
                if (denied.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) continue;
                throw denied;
            }
            var selected = select(selection, sourceId, kinds, selection.root().itemId());
            if (selected.isEmpty()) continue;
            var item = selected.get();
            if (!index.lock(workspace, item.itemId()).equals(item) || !recorded.add(workspace)) continue;
            var observed = observation(item, event);
            if (observed == null) continue;
            EventContext context = observed.context();
            String sourceKey = ScmEventIdentity.of(observed);
            var occurrence = observed instanceof ScmDomainEvent.PullRequestSynchronized ? EventType.NEW_VERSION : name;
            if ((observed instanceof ScmDomainEvent.PullRequestSynchronized
                            || observed instanceof ScmDomainEvent.PullRequestReady
                            || observed instanceof ScmDomainEvent.PullRequestDrafted
                            || observed instanceof ScmDomainEvent.PullRequestReopened)
                    && ScmEventIdentity.covers(
                            ledger.findNewestSourceKey(workspace, item.itemId(), occurrence.wire()), observed))
                continue;
            publisher.publishEvent(new ProviderOccasion(
                    item,
                    occurrence,
                    null,
                    hasOwnTime(event) ? actedAt : null,
                    context.isWebhook() ? FoundBy.WEBHOOK : FoundBy.SYNC,
                    actor(observed),
                    sourceKey,
                    context.isReported() ? null : new ItemEventInput.ProviderTime(actedAt),
                    changes.apply(observed),
                    part(observed)));
        }
    }

    /** A sync reads a review without the account that sent it. Its writer submitted it. */
    private static @Nullable Long actor(ScmDomainEvent.ContextualEvent event) {
        return event instanceof ScmDomainEvent.ReviewSubmitted submitted
                ? submitted.review().authorId()
                : event.context().actorUserId();
    }

    private static @Nullable Part part(ScmDomainEvent.ContextualEvent event) {
        var review = switch (event) {
            case ScmDomainEvent.ReviewSubmitted submitted -> submitted.review();
            case ScmDomainEvent.ReviewDismissed dismissed -> dismissed.review();
            default -> null;
        };
        return review == null ? null : new Part(PartType.REVIEW.wire(), Long.toString(review.nativeId()));
    }

    /** Only this workspace's history can say what a snapshot without a diff changed for its reader. */
    private ScmDomainEvent.@Nullable ContextualEvent observation(ItemRef item, ScmDomainEvent.ContextualEvent event) {
        boolean snapshot = switch (event) {
            case ScmDomainEvent.PullRequestUpdated change ->
                change.changedFields().isEmpty();
            case ScmDomainEvent.IssueUpdated issue -> issue.changedFields().isEmpty();
            default -> false;
        };
        if (!snapshot) {
            if (event instanceof ScmDomainEvent.PullRequestUpdated && recorded(item, EventType.UNKNOWN_CHANGE))
                return null;
            return event;
        }
        var previous =
                ledger.latestObservation(item.workspaceId(), item.itemId()).orElse(null);
        if (previous == null || (previous.getVersion() == null && previous.getFence() == null)) {
            meters.counter(
                            "hephaestus.work.snapshot.without.baseline",
                            "kind",
                            item.kind().value())
                    .increment();
            return null;
        }
        if (event instanceof ScmDomainEvent.PullRequestUpdated change) {
            var pull = change.pullRequest();
            String head = pull.headRefOid();
            String version = previous.getVersion();
            String prior = version == null
                    ? previous.getHead()
                    : ScmVersion.parseStored(version)
                            .map(ScmVersion.Parsed::head)
                            .orElse(null);
            if (head != null && prior != null && !head.equals(prior)) {
                return new ScmDomainEvent.PullRequestSynchronized(
                        pull, change.context().withSourceKey(ScmEventIdentity.push(pull.id(), prior, head)));
            }
        }
        if (!changed(item, previous)) return null;
        return event instanceof ScmDomainEvent.PullRequestUpdated && recorded(item, EventType.EDITED) ? null : event;
    }

    // A delivery with a diff and one without it describe one edit. The item lock orders their observations.
    private boolean recorded(ItemRef item, EventType event) {
        String name = event.wire();
        try {
            var version = versions.currentVersion(item);
            if (version.isPresent())
                return ledger.existsByWorkspaceIdAndItemIdAndNameAndItemVersion(
                        item.workspaceId(),
                        item.itemId(),
                        name,
                        version.orElseThrow().value());
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() != ItemCaptureCode.VERSION_UNAVAILABLE
                    && unavailable.code() != ItemCaptureCode.SOURCE_NOT_READY) throw unavailable;
        }
        try {
            return versions.pendingFence(item)
                    .filter(fence -> ledger.existsByWorkspaceIdAndItemIdAndNameAndPendingFence(
                            item.workspaceId(), item.itemId(), name, fence))
                    .isPresent();
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() == ItemCaptureCode.VERSION_UNAVAILABLE
                    || unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY) return false;
            throw unavailable;
        }
    }

    /** A snapshot without a diff can prove a new version, but cannot name the fields that moved. */
    private boolean changed(ItemRef item, ItemEventRepository.Observation previous) {
        try {
            if (previous.getFence() != null) {
                return versions.pendingFence(item)
                        .filter(now -> !now.equals(previous.getFence()))
                        .isPresent();
            }
            return previous.getVersion() != null
                    && versions.currentVersion(item)
                            .filter(now -> !now.value().equals(previous.getVersion()))
                            .isPresent();
        } catch (ItemCaptureException unavailable) {
            if (unavailable.code() == ItemCaptureCode.VERSION_UNAVAILABLE
                    || unavailable.code() == ItemCaptureCode.SOURCE_NOT_READY
                    || unavailable.code() == ItemCaptureCode.ITEM_NOT_VISIBLE) return false;
            throw unavailable;
        }
    }

    /** Whether {@code actedAt} gives the time of exactly this act, and not the last update of the work. */
    private static boolean hasOwnTime(ScmDomainEvent.ContextualEvent event) {
        return switch (event) {
            case ScmDomainEvent.PullRequestCreated ignored -> true;
            case ScmDomainEvent.PullRequestClosed ignored -> true;
            case ScmDomainEvent.PullRequestMerged ignored -> true;
            case ScmDomainEvent.PullRequestChecksCompleted ignored -> true;
            case ScmDomainEvent.ReviewSubmitted ignored -> true;
            // The timeline that a sync reads dates each request. A webhook dates only the pull request.
            case ScmDomainEvent.PullRequestReviewRequested asked ->
                asked.context().isSync();
            case ScmDomainEvent.IssueCreated ignored -> true;
            case ScmDomainEvent.IssueClosed ignored -> true;
            default -> false;
        };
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
            case ScmDomainEvent.PullRequestReviewRequested asked -> asked.askedAt();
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
}
