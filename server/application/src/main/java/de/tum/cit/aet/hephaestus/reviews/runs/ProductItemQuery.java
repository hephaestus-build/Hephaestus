package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RetainedOccasions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.adapter.SuppressedPeople;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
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
    private final StoredWorkReads stored;
    private final ItemReaders readers;
    private final ItemDescriptorRegistry descriptors;
    private final ReviewWriters writers;
    private final SuppressedPeople suppressed;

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

    /**
     * Those of {@code itemIds} that Hephaestus may use in a conversation now: nobody whose work one is, or who wrote a
     * part of its change, keeps it from AI. What a stored answer says about the work follows the same choice.
     */
    @Transactional(readOnly = true)
    public Set<Long> readableByAi(long workspaceId, Collection<Long> itemIds) {
        var readable = new HashSet<Long>();
        findAll(workspaceId, itemIds).forEach((id, item) -> {
            var access = stored.permissions(item).orElse(null);
            if (access != null
                    && access.permits(item, SourceUsePurpose.CONVERSATIONAL_MENTORING)
                    && access.partlyWithheld(Set.of(item), SourceReadAudience.PROCESSING)
                            .isEmpty()) readable.add(id);
        });
        return readable;
    }

    static ItemRef ref(long workspaceId, WorkItems.Stored row) {
        return new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId());
    }

    public ItemRef require(long workspaceId, long itemId) {
        return find(workspaceId, itemId).orElseThrow(() -> new EntityNotFoundException("Item", Long.toString(itemId)));
    }

    /** The item kind's checks source and what it says for this review, or empty when the kind has no checks. */
    public Optional<ItemChecksSource> checks(ItemKind kind) {
        return stored.reader(kind)
                .flatMap(WorkRead::checks)
                .filter(source -> source.kind().equals(kind));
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

    /** {@link WorkRead#hold}: the first reason that holds the item. */
    public Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId) {
        return stored.reader(pinned.item()).flatMap(read -> read.hold(pinned, eventId));
    }

    public boolean suppressed(List<PersonCopyIdentity> identities) {
        return suppressed.isSuppressed(identities);
    }

    /** {@link ReviewWriters#refusing}, for the source of the item. */
    public Set<Long> refusingWriters(ItemSnapshot pinned) {
        return writers.refusing(source(pinned.item()), pinned);
    }

    /** {@link WorkPins#refusedForNow}, for the source of the item. */
    public boolean refusedForNow(ItemRef item) {
        return stored.pins(item).filter(read -> read.refusedForNow(item)).isPresent();
    }

    /** {@link WorkRead#paused}, for the tool of the item. */
    public boolean toolPaused(ItemRef item) {
        return stored.reader(item).filter(read -> read.paused(item)).isPresent();
    }

    WorkPins source(ItemRef item) {
        return stored.pins(item).orElseThrow(() -> new InvalidInputException("The item has no reader."));
    }

    @Transactional(readOnly = true)
    public Optional<ItemRef> atUrl(long workspaceId, String url) {
        return resolveUrl(workspaceId, url, null);
    }

    @Transactional(readOnly = true)
    public Optional<ItemRef> atUrl(long workspaceId, String url, @Nullable String sourceKey) {
        return resolveUrl(workspaceId, url, sourceKey);
    }

    /**
     * Refuses an address of a tool that gives no answer now. Only the address and the connections decide, never the
     * work: a caller that hides work asks this first, so that hidden and unknown work get the same answer.
     */
    @Transactional(readOnly = true)
    public void requireToolAnswers(long workspaceId, String url) {
        requireToolAnswers(workspaceId, url, null);
    }

    @Transactional(readOnly = true)
    public void requireToolAnswers(long workspaceId, String url, @Nullable String sourceKey) {
        address(url).ifPresent(link -> requireToolAnswers(workspaceId, link, sourceKey));
    }

    private void requireToolAnswers(long workspaceId, URI link, @Nullable String sourceKey) {
        if (readers.away(workspaceId, link).entrySet().stream()
                .anyMatch(source -> named(source.getKey(), sourceKey) && readsWork(source.getValue())))
            throw new ItemCaptureException(
                    ItemCaptureCode.SOURCE_NOT_READY, "The tool of this address gives no answer now");
    }

    private static Optional<URI> address(String url) {
        try {
            return Optional.of(new URI(url))
                    .filter(link -> "https".equalsIgnoreCase(link.getScheme())
                            && link.getHost() != null
                            && link.getRawUserInfo() == null);
        } catch (URISyntaxException malformed) {
            return Optional.empty();
        }
    }

    private static boolean named(long connection, @Nullable String sourceKey) {
        return sourceKey == null || sourceKey.equals(Long.toString(connection));
    }

    private static boolean readsWork(String provider) {
        return WORK_KINDS.stream().anyMatch(kind -> kind.startsWith(provider + "."));
    }

    private Optional<ItemRef> resolveUrl(long workspaceId, String url, @Nullable String sourceKey) {
        var link = address(url).orElse(null);
        if (link == null) return Optional.empty();
        var item = stored(workspaceId, link, sourceKey);
        if (item.isEmpty()) requireToolAnswers(workspaceId, link, sourceKey);
        return item;
    }

    private Optional<ItemRef> stored(long workspaceId, URI link, @Nullable String sourceKey) {
        // Each connection that has the work, in the order of their ids.
        var found = new ArrayList<ItemRef>();
        for (var match : new TreeMap<>(readers.matches(workspaceId, link)).entrySet()) {
            long connection = match.getKey();
            if (!named(connection, sourceKey)) continue;
            var address = match.getValue();
            var kind = new ItemKind(address.kind());
            if (!kind.isRepositoryWork()) continue;
            long id = Long.parseLong(address.item());
            if (!found.isEmpty()
                    && (id != found.getFirst().itemId()
                            || !kind.equals(found.getFirst().kind()))) return Optional.empty();
            found.add(new ItemRef(workspaceId, id, kind, connection));
        }
        for (var item : found) {
            try {
                source(item).pin(item, null);
                return Optional.of(item);
            } catch (ItemCaptureException unavailable) {
                switch (unavailable.code()) {
                    case ITEM_REMOVED, ITEM_NOT_VISIBLE, CONSENT_WITHHELD, SOURCE_NOT_READY -> {
                        // Another connection can still read the item. An answer of its own would say that it exists.
                    }
                    default -> throw unavailable;
                }
            }
        }
        return Optional.empty();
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
