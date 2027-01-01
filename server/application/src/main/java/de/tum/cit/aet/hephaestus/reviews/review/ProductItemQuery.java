package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemFingerprintReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemHoldSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemToolPause;
import de.tum.cit.aet.hephaestus.work.spi.ItemUrlResolver;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.work.spi.RetainedOccasions;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class ProductItemQuery {
    private static final Logger log = LoggerFactory.getLogger(ProductItemQuery.class);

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
    private final List<ItemUrlResolver> urlResolvers;
    private final List<ItemChecksSource> checks;
    private final ObjectMapper mapper;
    private final List<ItemFingerprintReader> fingerprintReaders;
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
        var matched = urlResolvers.stream()
                .flatMap(resolver -> resolver.resolve(workspaceId, url, sourceKey).stream())
                .limit(2)
                .toList();
        if (matched.size() != 1) return Optional.empty();
        var item = matched.getFirst();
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

    /**
     * The current fingerprints of the item's sources, with why none could be read.
     *
     * @param unreadReason the capture code of the read that failed, {@code NO_CURRENT_WORK} for work that its source no
     *     longer shows, {@code NO_UNIQUE_SOURCE} for an item with no unambiguous source; null when the read ran
     */
    public record FingerprintRead(
            Map<SourceKind, String> fingerprints, @Nullable String unreadReason) {}

    /** A change between the pin and the queue must not give an old review the fingerprint of newer work. */
    Map<SourceKind, String> queued(ItemSnapshot pinned, Set<SourceKind> kinds, @Nullable UUID occasion) {
        var item = pinned.item();
        if (item.kind().isCapturedWork())
            return read(item, kinds, occasion, pinned.version()).fingerprints();
        if (fingerprintReaders.stream().anyMatch(reader -> reader.supports(item)))
            return read(item, kinds, occasion, null).fingerprints();
        return revision(item, pinned.version(), kinds).fingerprints();
    }

    private static FingerprintRead revision(ItemRef item, ItemVersion version, Set<SourceKind> kinds) {
        var fingerprints = new HashMap<SourceKind, String>();
        for (var kind : kinds)
            fingerprints.put(
                    kind,
                    new CanonicalDigest()
                            .add(item.kind().value())
                            .add(kind.value())
                            .add(version.value())
                            .addNullable(version.baseVersion())
                            .hex());
        return new FingerprintRead(Map.copyOf(fingerprints), null);
    }

    /**
     * Fingerprints of the currently readable source records, without a sandbox or a provider write. An
     * {@link ItemFingerprintReader} receives no submitted version, here or in {@link #sync}, so a captured
     * kind of work must have none.
     *
     * @param occasion the occasion that the capture being compared read: {@link ReviewSnapshot#occasion()}
     * @param submittedVersion the version to read of captured work; null reads the source's current work
     */
    public FingerprintRead read(
            ItemRef item, Set<SourceKind> kinds, @Nullable UUID occasion, @Nullable ItemVersion submittedVersion) {
        if (kinds.isEmpty()) return new FingerprintRead(Map.of(), null);
        var matching =
                sources.stream().filter(candidate -> candidate.supports(item)).toList();
        var readers = fingerprintReaders.stream()
                .filter(reader -> reader.supports(item))
                .toList();
        if (matching.size() != 1 || readers.size() > 1) return new FingerprintRead(Map.of(), "NO_UNIQUE_SOURCE");
        try {
            if (!readers.isEmpty())
                return new FingerprintRead(readers.getFirst().fingerprints(item, kinds, occasion, mapper), null);
            var source = matching.getFirst();
            ItemSnapshot current;
            try {
                if (!item.kind().isCapturedWork()) {
                    var version = source.currentVersion(item)
                            .orElseGet(() -> source.pin(item, null).version());
                    return revision(item, version, kinds);
                }
                current = source.pin(item, submittedVersion);
            } catch (ItemCaptureException unavailable) {
                // Work that its source no longer shows, as current() named it; any other code is the read's failure.
                if (unavailable.code() == ItemCaptureCode.ITEM_REMOVED
                        || unavailable.code() == ItemCaptureCode.ITEM_NOT_VISIBLE
                        || unavailable.code() == ItemCaptureCode.CONSENT_WITHHELD)
                    return new FingerprintRead(Map.of(), "NO_CURRENT_WORK");
                throw unavailable;
            }
            // A submitted board can expire between pinning its version and reading its stored selection.
            return new FingerprintRead(
                    ItemSource.recordFingerprints(source::capture, current, kinds, occasion, mapper), null);
        } catch (ItemCaptureException unavailable) {
            // A submitted version can end between its pin and the source read.
            if (submittedVersion != null && unavailable.code() == ItemCaptureCode.ITEM_REMOVED)
                return new FingerprintRead(Map.of(), "NO_CURRENT_WORK");
            // Every source then reads as unverifiable, so the code is the only answer to why. It holds no content.
            log.info(
                    "Current source fingerprints unreadable: itemId={}, captureCode={}",
                    item.itemId(),
                    unavailable.code());
            return new FingerprintRead(Map.of(), unavailable.code().name());
        }
    }

    /**
     * Brings this server's copy of what {@link #read} reads up to date with the provider. It may call the
     * provider, so it runs with no transaction; the read after it stays local.
     */
    public void sync(ItemRef item, Set<SourceKind> kinds, @Nullable UUID occasion) {
        if (kinds.isEmpty()) return;
        var readers = fingerprintReaders.stream()
                .filter(reader -> reader.supports(item))
                .toList();
        if (readers.size() == 1) readers.getFirst().sync(item, kinds, occasion);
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
