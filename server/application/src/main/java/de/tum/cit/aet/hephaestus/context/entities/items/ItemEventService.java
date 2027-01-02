package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEvent;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventChangeRepository;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.ReviewRefusalRecorder;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class ItemEventService {
    private static final Logger log = LoggerFactory.getLogger(ItemEventService.class);

    private final ItemEventRepository repository;
    private final OwnerScope owners;
    private final ItemEventChangeRepository changes;
    private final IntegrationManifestRegistry manifests;
    private final ItemRepository items;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;
    private final ItemEventLedgerProperties properties;
    private final MeterRegistry meters;
    private @Nullable StoredEvents inbox;

    /** Only a server handles provider events, so another process has no inbox. */
    @Autowired(required = false)
    public void setInbox(StoredEvents events) {
        inbox = events;
    }

    /**
     * Tells an operator that a record that Hephaestus stored of the work cannot serve an occasion. Only a repair of the
     * record helps. The occasion's ids name the record. Neither the message nor its cause is logged: they can quote it.
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void reportInvalidRecord(long workspaceId, long itemId, UUID eventId, ItemCaptureException invalid) {
        if (invalid.code() != ItemCaptureCode.STORED_RECORD_INVALID)
            throw new IllegalArgumentException("Only an invalid stored record is reported");
        log.error(
                "A stored record of the work is invalid, so the occasion is withheld: workspaceId={}, itemId={},"
                        + " eventId={}, reason={}",
                workspaceId,
                itemId,
                eventId,
                invalid.code());
        ReviewRefusalRecorder.record(meters, "submission", invalid.code().name());
    }

    @Transactional(readOnly = true)
    public Optional<ItemEventView> find(long workspaceId, UUID eventId) {
        var result = new ArrayList<ItemEventView>(1);
        owners.inWorkspaceJob(
                workspaceId,
                () -> repository
                        .findByIdAndWorkspaceId(eventId, workspaceId)
                        .flatMap(event -> items.findByIdAndWorkspaceId(event.getItemId(), workspaceId)
                                .map(item -> new ItemEventView(
                                        event.getItemId(),
                                        item.getKind(),
                                        EventType.of(event.getName()),
                                        event.getItemVersion(),
                                        event.getStopReason(),
                                        event.getRecordedAt())))
                        .ifPresent(result::add));
        return result.stream().findFirst();
    }

    /** Empty until the first opening. A withheld opening without a fence can still acquire a version. */
    public Optional<Boolean> opening(ItemRef item, EventType name) {
        return Optional.ofNullable(repository.hasOpeningRecord(item.workspaceId(), item.itemId(), name.wire()));
    }

    public void unavailable(ItemCaptureCode code) {
        ReviewRefusalRecorder.record(meters, "submission", code.name());
    }

    public UUID record(ItemEventInput input) {
        // No unique key covers a row with no version, so the item lock serializes the existence check.
        var kind = input.itemVersion() == null
                ? items.lockKind(input.workspaceId(), input.itemId())
                : items.kind(input.workspaceId(), input.itemId());
        boolean oncePerVersion = oncePerVersion(kind, input.name(), input.sourceKey());
        UUID id = UUID.randomUUID();
        String version = input.itemVersion();
        var stop = stopped(input);
        String evidence = input.evidence();
        // The event and the Reviews that reference it keep this record until erasure or event deletion.
        Instant now = clock.instant();
        var part = input.part();
        String partType = part == null ? null : part.type();
        String partKey = part == null ? null : part.key();
        if (version == null) {
            var fence = Objects.requireNonNull(input.pendingFence());
            if (repository.insertUnresolvedIfAbsent(
                            id,
                            input.workspaceId(),
                            input.itemId(),
                            input.name().wire(),
                            fence,
                            input.sourceKey(),
                            input.occurredAt(),
                            now,
                            input.foundBy().name(),
                            input.actorUserId(),
                            stop == null ? null : stop.name(),
                            stop == null ? now.plus(properties.pendingRetryAfter()) : null,
                            evidence,
                            partType,
                            partKey,
                            input.onBehalfOfUserId(),
                            oncePerVersion)
                    == 1) {
                changes.insert(input.workspaceId(), id, input.changes());
                publisher.publishEvent(new ItemEventRecorded(input.workspaceId(), id, input.itemId()));
                return id;
            }
            if (!oncePerVersion) return bySource(input).orElseThrow().getId();
            return repository
                    .findByWorkspaceIdAndItemIdAndNameAndItemVersionIsNullAndPendingFenceAndPartTypeAndPartKey(
                            input.workspaceId(), input.itemId(), input.name().wire(), fence, partType, partKey)
                    .or(() -> bySource(input))
                    .orElseThrow()
                    .getId();
        }
        int inserted = repository.insertIfAbsent(
                id,
                input.workspaceId(),
                input.itemId(),
                input.name().wire(),
                version,
                input.sourceKey(),
                input.occurredAt(),
                now,
                input.foundBy().name(),
                input.actorUserId(),
                input.requestedById(),
                stop == null ? null : stop.name(),
                evidence,
                partType,
                partKey,
                input.onBehalfOfUserId(),
                oncePerVersion);
        // A redelivered occasion keeps the evidence and the changes of its first record.
        if (inserted == 1) {
            changes.insert(input.workspaceId(), id, input.changes());
            publisher.publishEvent(new ItemEventRecorded(input.workspaceId(), id, input.itemId()));
            return id;
        }
        // A conflict is a redelivery of one provider event, found by its source key, or a second occasion at a version
        // that keeps one occasion of the name. An event that repeats at a version always has a source key, so it never
        // reaches the version lookup, which could match more than one of its rows.
        var existing = bySource(input)
                .or(() -> repository.findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
                        input.workspaceId(), input.itemId(), input.name().wire(), version, partType, partKey))
                .orElseThrow();
        return existing.getId();
    }

    private @Nullable Stop stopped(ItemEventInput input) {
        var found = input.providerTime();
        if (inbox == null) return null;
        if (found != null && found.actedAt() == null) return Stop.TIME_UNKNOWN;
        return (found == null ? inbox.isTooLateToRespond() : inbox.isTooLateToRespond(found.actedAt()))
                ? Stop.ARRIVED_LATE
                : null;
    }

    /** Records an occasion that cannot be pinned now or identified for a later pin. */
    public void recordWithheld(
            ItemRef item,
            EventType name,
            @Nullable Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable String sourceKey,
            List<ItemEventChange> changed,
            ItemEventInput.@Nullable Part part) {
        long workspaceId = item.workspaceId();
        boolean oncePerVersion = oncePerVersion(items.kind(workspaceId, item.itemId()), name, sourceKey);
        UUID id = UUID.randomUUID();
        if (repository.insertSettledIfAbsent(new ItemEventRepository.SettledOccasion(
                        id,
                        workspaceId,
                        item.itemId(),
                        name.wire(),
                        sourceKey,
                        occurredAt,
                        clock.instant(),
                        foundBy,
                        actorUserId,
                        part,
                        oncePerVersion))
                != 1) return;
        changes.insert(workspaceId, id, changed);
        publisher.publishEvent(new ItemEventRecorded(workspaceId, id, item.itemId()));
    }

    private boolean oncePerVersion(Optional<String> stored, EventType name, @Nullable String sourceKey) {
        var kind = stored.map(ItemKind::new)
                .orElseThrow(() -> new IllegalArgumentException("Item does not belong to workspace"));
        boolean once = manifests.oncePerVersion(kind, name);
        if (!once && sourceKey == null)
            throw new IllegalArgumentException("An event that can repeat at a version needs its own identity");
        return once;
    }

    /** The occasion an earlier delivery of the same provider event recorded, whatever version it named. */
    private Optional<ItemEvent> bySource(ItemEventInput input) {
        String sourceKey = input.sourceKey();
        var part = input.part();
        return sourceKey == null
                ? Optional.empty()
                : repository.findByWorkspaceIdAndItemIdAndNameAndSourceKeyAndPartTypeAndPartKey(
                        input.workspaceId(),
                        input.itemId(),
                        input.name().wire(),
                        sourceKey,
                        part == null ? null : part.type(),
                        part == null ? null : part.key());
    }

    /** Open occasions on the item that still have no pinned version, oldest first. Reads no retained record. */
    @Transactional(readOnly = true)
    public List<Unresolved> unresolved(long workspaceId, long itemId) {
        return repository
                .findUnresolved(workspaceId, itemId, clock.instant().minus(properties.pendingLapseAfter()))
                .stream()
                .map(event -> new Unresolved(
                        event.getId(), EventType.of(event.getName()), Objects.requireNonNull(event.getPendingFence())))
                .toList();
    }

    public record Unresolved(UUID id, EventType name, String pendingFence) {}

    /**
     * What an unresolved occasion retained, read once to complete it: its record, an
     * {@link ItemEventInput#unretained} statement, or null when it retained nothing.
     */
    @Transactional(readOnly = true)
    public @Nullable String pendingEvidence(long workspaceId, UUID eventId) {
        return repository
                .findPendingEvidence(workspaceId, eventId)
                .filter(ItemEventRepository.EvidenceRow::getRetained)
                .map(row -> {
                    var retained = retained(row);
                    var record = retained.record();
                    return record != null
                            ? record
                            : ItemEventInput.unretained(Objects.requireNonNull(retained.unretained()));
                })
                .orElse(null);
    }

    /**
     * Pins the exact version an unresolved occasion now has and offers it for review. An occasion whose version
     * another occasion of the same name and part already holds is withheld as a duplicate version, unless the event can
     * repeat at a version.
     *
     * @param evidence the occasion's retained evidence completed with what the version adds, or an
     *     {@link ItemEventInput#unretained} statement when the source cannot complete it; it never introduces evidence
     *     the occasion did not retain
     * @return whether the occasion now holds the version
     */
    public boolean pin(long workspaceId, long itemId, Unresolved event, String itemVersion, @Nullable String evidence) {
        if (evidence != null && !ItemEventInput.fits(evidence))
            throw new IllegalArgumentException("Invalid item event evidence");
        if (repository.holdsVersion(workspaceId, itemId, event.id(), itemVersion)) {
            stop(workspaceId, itemId, event, Stop.DUPLICATE_VERSION);
            return false;
        }
        if (repository.pin(
                        workspaceId,
                        event.id(),
                        itemVersion,
                        evidence,
                        clock.instant().minus(properties.pendingLapseAfter()))
                != 1) return false;
        publisher.publishEvent(new ItemEventRecorded(workspaceId, event.id(), itemId));
        return true;
    }

    /**
     * The evidence of exactly this pinned occasion of this item. No current record can replace it.
     */
    @Transactional(readOnly = true)
    public RetainedEvidence evidence(long workspaceId, long itemId, UUID eventId) {
        var row = repository.findEvidence(workspaceId, itemId, eventId).orElse(null);
        if (row == null || row.getItemVersion() == null) return RetainedEvidence.missing(RetainedEvidence.UNKNOWN);
        // A follow-up keeps no record of its own: it reads its review's occasion, while that occasion is retained.
        var source = carriedFrom(row);
        if (source != null) {
            var original = repository.findEvidence(workspaceId, itemId, source).orElse(null);
            return original == null
                            || !Objects.equals(original.getItemVersion(), row.getItemVersion())
                            || !original.getRetained()
                    ? RetainedEvidence.missing(RetainedEvidence.NOT_RETAINED)
                    : retained(original);
        }
        return row.getRetained() ? retained(row) : RetainedEvidence.missing(RetainedEvidence.NOT_RETAINED);
    }

    /** The open pull requests that close the issue of this event, if the event edited the words of the issue. */
    @Transactional(readOnly = true)
    public List<Long> openWorkClosing(long workspaceId, UUID eventId) {
        return repository.openWorkClosing(workspaceId, eventId);
    }

    /** The source key of a follow-up occasion ({@link EventType#CARRIED}) that a review's own occasion asked for. */
    public static String carriedFrom(UUID occasion) {
        return CARRIED_FROM + occasion;
    }

    private static final String CARRIED_FROM = "carried-from:";

    private static @Nullable UUID carriedFrom(ItemEventRepository.EvidenceRow row) {
        var key = row.getSourceKey();
        if (!row.getName().equals(EventType.CARRIED.wire()) || key == null || !key.startsWith(CARRIED_FROM))
            return null;
        return UUID.fromString(key.substring(CARRIED_FROM.length()));
    }

    private RetainedEvidence retained(ItemEventRepository.EvidenceRow row) {
        var unretained = row.getUnretained();
        if (unretained != null) return RetainedEvidence.missing(unretained);
        var record = row.getEvidence();
        return record == null
                ? RetainedEvidence.missing(RetainedEvidence.NOT_RETAINED)
                : new RetainedEvidence(record, null, row.getItemVersion());
    }

    /**
     * An event keeps its record until deletion or erasure.
     *
     * @param unretained {@link #NOT_RETAINED} for an occasion recorded without evidence, {@link #UNKNOWN} for no such
     *     pinned occasion, or the {@link ItemEventInput#unretained} reason that core or its source stated
     * @param itemVersion the version that the ledger pinned for the occasion whose record this is, null while the
     *     occasion is pending; a record that names another version is corrupt
     */
    public record RetainedEvidence(
            @Nullable String record,
            @Nullable String unretained,
            @Nullable String itemVersion) {
        public static final String NOT_RETAINED = "NOT_RETAINED";
        public static final String UNKNOWN = "UNKNOWN";

        public RetainedEvidence {
            if ((record == null) == (unretained == null))
                throw new IllegalArgumentException("Invalid retained evidence");
        }

        static RetainedEvidence missing(String reason) {
            return new RetainedEvidence(null, reason, null);
        }
    }

    /** States that every occasion on an item no longer in the workspace's source keeps no record and no value. */
    public void forgetEvidence(long workspaceId, long itemId) {
        publisher.publishEvent(new SourceErased(workspaceId, SourceDependencies.item(workspaceId, itemId)));
        repository.forgetItemEvidence(workspaceId, itemId, ItemEventInput.REMOVED);
    }

    /** The source holds the item lock while checking the fence and recording the outcome. */
    public void stop(long workspaceId, long itemId, Unresolved event, Stop reason) {
        if (repository.stop(workspaceId, itemId, event.id(), reason.name()) == 1)
            publisher.publishEvent(new ItemEventRecorded(workspaceId, event.id(), itemId));
    }

    public List<UUID> matching(long workspaceId, long itemId, String version) {
        // Ending a review in the account erasure transaction still needs the item's workspace.
        var ids = new ArrayList<UUID>();
        owners.inWorkspaceJob(workspaceId, () -> ids.addAll(repository.matching(workspaceId, itemId, version)));
        return ids;
    }

    public void requestPins(Instant now, int batch) {
        for (var pin : repository.requestPins(
                now, now.minus(properties.pendingLapseAfter()), now.plus(properties.pendingRetryAfter()), batch))
            publisher.publishEvent(
                    new ItemEventVersionRequested(pin.getWorkspaceId(), pin.getEventId(), pin.getItemId()));
    }
}
