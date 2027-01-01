package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemHoldSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemToolPause;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.work.spi.RetainedOccasions;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class ProductItemQuery {

    // A submitted review also embeds mutable parent context; its own events retain currentness authority.
    private static final Set<String> WORK_KINDS = Set.of(
            ItemKind.GITHUB_ISSUE,
            ItemKind.GITHUB_PULL_REQUEST,
            ItemKind.GITLAB_WORK_ITEM,
            ItemKind.GITLAB_MERGE_REQUEST);
    private final WorkItems rows;
    private final List<ItemSource> sources;
    private final List<ItemHoldSource> holds;
    private final List<ItemToolPause> pauses;
    private final ItemReaders readers;
    private final List<ItemChecksSource> checks;
    private final ItemDescriptorRegistry descriptors;
    private final ReviewWriters writers;

    public Optional<ItemRef> find(long workspaceId, long itemId) {
        return rows.items(workspaceId, Set.of(itemId)).stream()
                .filter(row -> row.removedAt() == null)
                .findFirst()
                .map(row -> ref(workspaceId, row));
    }

    /** {@link #find}, also for an item that its source no longer shows. */
    public Optional<ItemRef> findAlsoRemoved(long workspaceId, long itemId) {
        return rows.items(workspaceId, Set.of(itemId)).stream().findFirst().map(row -> ref(workspaceId, row));
    }

    /** {@link #find} for many items, keyed by item id; an item that is gone or elsewhere is absent. */
    public Map<Long, ItemRef> findAll(long workspaceId, Collection<Long> itemIds) {
        return findAll(workspaceId, itemIds, new HashMap<>());
    }

    public Optional<Long> submissionId(long workspaceId, long itemId) {
        return rows.items(workspaceId, Set.of(itemId)).stream().findFirst().map(WorkItems.Stored::submissionId);
    }

    public Map<Long, ItemRef> findAll(long workspaceId, Collection<Long> itemIds, Map<Long, Long> parents) {
        if (itemIds.isEmpty()) return Map.of();
        Map<Long, ItemRef> refs = new HashMap<>();
        rows.items(workspaceId, Set.copyOf(itemIds)).stream()
                .filter(row -> row.removedAt() == null)
                .forEach(row -> {
                    refs.put(row.id(), ref(workspaceId, row));
                    if (row.parentId() != null) parents.put(row.id(), row.parentId());
                });
        return refs;
    }

    static ItemRef ref(long workspaceId, WorkItems.Stored row) {
        return new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId());
    }

    public ItemRef require(long workspaceId, long itemId) {
        return find(workspaceId, itemId).orElseThrow(() -> new EntityNotFoundException("Item", Long.toString(itemId)));
    }

    /** The item kind's checks source and what it says for this review, or empty when the kind has no checks. */
    public Optional<ItemChecksSource> checks(ItemKind kind) {
        return checks.stream().filter(source -> source.kind().equals(kind)).findFirst();
    }

    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion version) {
        return source(item).pin(item, version);
    }

    /** The state of the work as it is now: {@link ItemWriterSource#currentState}, or what the pin of the item states. */
    public Map<String, String> currentState(ItemRef item) {
        var source = source(item);
        return source instanceof ItemWriterSource written
                ? written.currentState(item)
                : source.pin(item, null).state();
    }

    /** Whether the pin of the item can fail for the AI choice of a person who wrote it. */
    boolean pinReadsAiChoices(ItemRef item) {
        return source(item) instanceof ItemWriterSource;
    }

    /** Call pin on the source bean so Spring applies the transaction that the source declares. */
    public ItemSnapshot pinOccasion(ItemRef item, ItemVersion version, UUID eventId) {
        var source = source(item);
        return source instanceof RetainedOccasions retained
                ? retained.pinOccasion(item, version, eventId)
                : source.pin(item, version);
    }

    /** The event that a review answers, when it recorded the version that the review pins. */
    WorkItems.Event requireEvent(long workspaceId, long itemId, UUID eventId, ItemVersion version) {
        var fact = rows.event(workspaceId, itemId, eventId);
        if (!version.value().equals(fact.itemVersion()))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The event version does not match the review.");
        return fact;
    }

    /** {@link ItemHoldSource#hold}: the first reason that holds the item. */
    public Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId) {
        return holds.stream()
                .flatMap(source -> source.hold(pinned, eventId).stream())
                .findFirst();
    }

    /** {@link ReviewWriters#refusing}, for the source of the item. */
    Set<Long> refusingWriters(ItemSnapshot pinned) {
        return writers.refusing(source(pinned.item()), pinned);
    }

    /** {@link ItemSource#refusedForNow}, for the source of the item. */
    public boolean refusedForNow(ItemRef item) {
        return sources.stream().anyMatch(source -> source.supports(item) && source.refusedForNow(item));
    }

    /** {@link ItemToolPause#paused}, for the tool of the item. */
    public boolean toolPaused(ItemRef item) {
        return pauses.stream().anyMatch(pause -> pause.paused(item));
    }

    ItemSource source(ItemRef item) {
        var matched = sources.stream().filter(s -> s.supports(item)).toList();
        if (matched.size() != 1) throw new InvalidInputException("The item has no unambiguous source.");
        return matched.getFirst();
    }

    @Transactional(readOnly = true)
    public Optional<ItemRef> atUrl(long workspaceId, String url) {
        return resolveUrl(workspaceId, url, null);
    }

    @Transactional(readOnly = true)
    public Optional<ItemRef> atUrl(long workspaceId, String url, @Nullable String sourceKey) {
        return resolveUrl(workspaceId, url, sourceKey);
    }

    private Optional<ItemRef> resolveUrl(long workspaceId, String url, @Nullable String sourceKey) {
        URI link;
        try {
            link = new URI(url);
        } catch (URISyntaxException malformed) {
            return Optional.empty();
        }
        if (!"https".equalsIgnoreCase(link.getScheme()) || link.getHost() == null || link.getRawUserInfo() != null)
            return Optional.empty();
        ItemRef item = null;
        var active = readers.active(workspaceId);
        for (long connection : active.keySet().stream().sorted().toList()) {
            if (sourceKey != null && !sourceKey.equals(Long.toString(connection))) continue;
            String prefix = active.get(connection) + ".";
            if (WORK_KINDS.stream().noneMatch(kind -> kind.startsWith(prefix))) continue;
            try {
                var reader = readers.bind(workspaceId, connection, 0, ItemReaders.Purpose.WORK);
                var match = reader.match(link).orElse(null);
                if (match == null) continue;
                var address = match.address();
                var kind = new ItemKind(address.kind());
                if (!kind.isRepositoryWork()) continue;
                long id = Long.parseLong(address.item());
                if (item != null && (id != item.itemId() || !kind.equals(item.kind()))) return Optional.empty();
                if (item == null) item = new ItemRef(workspaceId, id, kind, connection);
            } catch (SecurityException unavailable) {
                // A revoked connection contributes no address.
            }
        }
        if (item == null) return Optional.empty();
        try {
            source(item).pin(item, null);
            return Optional.of(item);
        } catch (ItemCaptureException unavailable) {
            return switch (unavailable.code()) {
                case ITEM_REMOVED, ITEM_NOT_VISIBLE, CONSENT_WITHHELD, SOURCE_NOT_READY -> Optional.empty();
                default -> throw unavailable;
            };
        }
    }

    /** Whether {@link #currentWorkVersion} can know the version of an item of this kind. */
    static boolean hasWorkVersion(String kind) {
        return WORK_KINDS.contains(kind);
    }

    /**
     * The version of an issue's or a pull request's work as Hephaestus stores it now, read within the caller's
     * transaction. Any other kind is unknown without a read of its source. A capture failure propagates.
     */
    public CurrentWorkVersion currentWorkVersion(long workspaceId, long itemId) {
        var row = rows.items(workspaceId, Set.of(itemId)).stream().findFirst().orElseThrow();
        if (!hasWorkVersion(row.kind())) return CurrentWorkVersion.Unknown.INSTANCE;
        if (row.removedAt() != null) return CurrentWorkVersion.Removed.INSTANCE;
        var item = ref(workspaceId, row);
        try {
            return source(item)
                    .currentVersion(item)
                    .<CurrentWorkVersion>map(version -> new CurrentWorkVersion.Known(version.value()))
                    .orElse(CurrentWorkVersion.Unknown.INSTANCE);
        } catch (ItemCaptureException unavailable) {
            return switch (unavailable.code()) {
                case SOURCE_NOT_READY, VERSION_UNAVAILABLE, ITEM_NOT_VISIBLE, ITEM_REMOVED, CONSENT_WITHHELD ->
                    CurrentWorkVersion.Unknown.INSTANCE;
                case CAPTURE_FAILED,
                        SOURCE_TOO_LARGE,
                        CHECKOUT_UNVERIFIED,
                        UNREADABLE_FILE_KIND,
                        STORED_RECORD_INVALID -> throw unavailable;
                // Only an event review reads an occasion; the current work never does.
                case OCCASION_EVIDENCE_UNAVAILABLE ->
                    throw new IllegalStateException("The current work does not read an occasion", unavailable);
            };
        }
    }

    /** Independent parts have their own receipts. A submitted board is fixed by its submission. */
    public Currentness compareRevision(ItemRef item, ItemVersion pinned) {
        try {
            var reader = source(item);
            if (item.kind().isCapturedWork())
                return reader.pin(item, pinned).version().equals(pinned) ? Currentness.CURRENT : Currentness.STALE;
            var now = reader.currentVersion(item);
            if (now.isEmpty()) return Currentness.UNVERIFIABLE;
            var descriptor = descriptors.require(item.kind());
            return descriptor.providerVersion(now.orElseThrow()).equals(descriptor.providerVersion(pinned))
                    ? Currentness.CURRENT
                    : Currentness.STALE;
        } catch (ItemCaptureException failure) {
            return failure.code() == ItemCaptureCode.ITEM_REMOVED ? Currentness.STALE : Currentness.UNVERIFIABLE;
        } catch (InvalidInputException | SecurityException unavailable) {
            return Currentness.UNVERIFIABLE;
        }
    }

    public sealed interface CurrentWorkVersion
            permits CurrentWorkVersion.Known, CurrentWorkVersion.Unknown, CurrentWorkVersion.Removed {
        record Known(String value) implements CurrentWorkVersion {}

        enum Unknown implements CurrentWorkVersion {
            INSTANCE
        }

        enum Removed implements CurrentWorkVersion {
            INSTANCE
        }
    }
}
