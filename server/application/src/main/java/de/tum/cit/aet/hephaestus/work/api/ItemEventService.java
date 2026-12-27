package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.metrics.ReviewRefusalRecorder;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEvent;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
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
@RequiredArgsConstructor
@Transactional
public class ItemEventService {
    private static final Logger log = LoggerFactory.getLogger(ItemEventService.class);

    private final ItemEventRepository repository;
    private final ItemRepository items;
    private final ApplicationEventPublisher publisher;
    private final Clock clock;
    private final ItemEventLedgerProperties properties;
    private final MeterRegistry meters;
    private @Nullable EvaluationObservations evaluation;
    private @Nullable StoredEvents inbox;

    @Autowired(required = false)
    public void setEvaluationObservations(EvaluationObservations observer) {
        evaluation = observer;
    }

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
        return repository
                .findByIdAndWorkspaceId(eventId, workspaceId)
                .map(event -> new ItemEventView(
                        new ItemEventName(event.getName()),
                        event.getItemVersion(),
                        event.getState(),
                        event.getOccurredAt()));
    }

    public UUID record(ItemEventInput input) {
        requireEventItem(input.workspaceId(), input.itemId(), input.name());
        UUID id = UUID.randomUUID();
        String version = input.itemVersion();
        String evidence = input.evidence();
        // Frozen at observation: no later decision, review or retry extends how long the record may be used.
        Instant now = clock.instant();
        Instant evidenceExpiresAt = evidence == null ? null : now.plus(properties.retainFor());
        if (version == null) {
            var fence = Objects.requireNonNull(input.pendingFence());
            // No unique key covers a row with no version, so the item lock serializes the existence check.
            items.lockByIdAndWorkspaceId(input.itemId(), input.workspaceId());
            if (repository.insertUnresolvedIfAbsent(
                            id,
                            input.workspaceId(),
                            input.itemId(),
                            input.name().value(),
                            fence,
                            input.sourceKey(),
                            input.occurredAt(),
                            input.foundBy().name(),
                            input.actorUserId(),
                            now,
                            now.plus(properties.pendingRetryAfter()),
                            evidence,
                            evidenceExpiresAt)
                    == 1) {
                offer(input, id);
                return id;
            }
            return repository
                    .findByWorkspaceIdAndItemIdAndNameAndItemVersionIsNullAndPendingFence(
                            input.workspaceId(), input.itemId(), input.name().value(), fence)
                    .or(() -> bySource(input))
                    .orElseThrow()
                    .getId();
        }
        int inserted = repository.insertIfAbsent(
                id,
                input.workspaceId(),
                input.itemId(),
                input.name().value(),
                version,
                input.sourceKey(),
                input.occurredAt(),
                input.foundBy().name(),
                input.actorUserId(),
                input.requestedById(),
                now,
                evidence,
                evidenceExpiresAt);
        // A redelivered occasion keeps the evidence of its first record.
        if (inserted == 1) {
            offer(input, id);
            return id;
        }
        // A conflict is a redelivery of one provider event, found by its source key, or a second occasion at a version
        // that keeps one occasion of the name. The checks event repeats per version and always has a source key, so
        // it never reaches the version lookup, which could match more than one of its rows.
        var existing = bySource(input)
                .or(() -> repository.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                        input.workspaceId(), input.itemId(), input.name().value(), version))
                .orElseThrow();
        observeSource(input.workspaceId(), input.itemId(), input.name());
        return existing.getId();
    }

    /**
     * Offers a new occasion for a review. One that comes too late, such as old work that a first sync finds, only
     * ends the results that it outdates.
     */
    private void offer(ItemEventInput input, UUID id) {
        var found = input.providerTime();
        if (inbox != null && (found == null ? inbox.isTooLateToRespond() : inbox.isTooLateToRespond(found.actedAt()))) {
            decide(
                    input.workspaceId(),
                    id,
                    ItemEventState.RECORDED,
                    ItemEventState.EXPIRED,
                    ReviewRequestReason.PENDING_DEADLINE_EXCEEDED);
            observeSource(input.workspaceId(), input.itemId(), input.name());
            return;
        }
        publisher.publishEvent(new ItemEventRecorded(input.workspaceId(), id, input.itemId()));
    }

    /** Records an occasion that cannot be pinned now or identified for a later pin. */
    public void recordWithheld(
            ItemRef item,
            ItemEventName name,
            Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable String sourceKey) {
        long workspaceId = item.workspaceId();
        requireEventItem(workspaceId, item.itemId(), name);
        var next = OccasionSettlement.next(
                        ItemEventState.RECORDED,
                        OccasionSettlement.Role.NEWEST,
                        OccasionSettlement.Outcome.OCCASION_UNAVAILABLE,
                        null)
                .orElseThrow();
        if (!(next instanceof OccasionSettlement.Next.Decide withheld))
            throw new IllegalStateException("An occasion without a version or fence must be withheld");
        UUID id = UUID.randomUUID();
        var reason = Objects.requireNonNull(withheld.reason());
        // A row without a version or fence must be withheld from its first write.
        int inserted = repository.insertSettledIfAbsent(new ItemEventRepository.SettledOccasion(
                id,
                workspaceId,
                item.itemId(),
                name.value(),
                sourceKey,
                occurredAt,
                foundBy,
                actorUserId,
                withheld.state(),
                reason,
                clock.instant()));
        if (inserted == 1 && evaluation != null)
            evaluation.record(new EvaluationObservations.Silence(workspaceId, id, reason));
    }

    private void requireEventItem(long workspaceId, long itemId, ItemEventName name) {
        var item = items.findByIdAndWorkspaceId(itemId, workspaceId)
                .orElseThrow(() -> new IllegalArgumentException("Item does not belong to workspace"));
        if (!name.value().startsWith(item.getKind().value() + "."))
            throw new IllegalArgumentException("Event does not belong to item kind");
    }

    /** The occasion an earlier delivery of the same provider event recorded, whatever version it named. */
    private Optional<ItemEvent> bySource(ItemEventInput input) {
        String sourceKey = input.sourceKey();
        return sourceKey == null
                ? Optional.empty()
                : repository.findByWorkspaceIdAndItemIdAndNameAndSourceKey(
                        input.workspaceId(), input.itemId(), input.name().value(), sourceKey);
    }

    /** The source key of the newest occasion of this name. Null if there is none, or if it has no key. */
    @Transactional(readOnly = true)
    public @Nullable String newestSourceKey(long workspaceId, long itemId, ItemEventName name) {
        return repository.findNewestSourceKey(workspaceId, itemId, name.value());
    }

    /** Open occasions on the item that still have no pinned version, oldest first. Reads no retained record. */
    @Transactional(readOnly = true)
    public List<Unresolved> unresolved(long workspaceId, long itemId) {
        return repository.findUnresolved(workspaceId, itemId).stream()
                .map(event -> new Unresolved(
                        event.getId(),
                        new ItemEventName(event.getName()),
                        ItemEventState.valueOf(event.getState()),
                        Objects.requireNonNull(event.getPendingFence())))
                .toList();
    }

    public record Unresolved(UUID id, ItemEventName name, ItemEventState state, String pendingFence) {}

    /** The pinned occasions of the item that no review started and none withheld yet, oldest first. */
    @Transactional(readOnly = true)
    public List<Open> open(long workspaceId, long itemId) {
        return openRows(repository.findOpen(workspaceId, itemId));
    }

    /** The open occasions of this window, locked until the caller settles them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Open> lockOpen(long workspaceId, long itemId, Collection<UUID> ids) {
        return openRows(repository.lockOpen(workspaceId, itemId, ids));
    }

    private static List<Open> openRows(List<ItemEventRepository.OpenRow> rows) {
        return rows.stream()
                .map(row -> new Open(
                        row.getId(),
                        new ItemEventName(row.getName()),
                        row.getItemVersion(),
                        ItemEventState.valueOf(row.getState()),
                        row.getReason() == null ? null : ReviewRequestReason.valueOf(row.getReason()),
                        row.getOccurredAt(),
                        row.getDecidedAt()))
                .toList();
    }

    /**
     * An occasion that waits for its readiness edge.
     *
     * @param decidedAt when it began to wait for {@code reason}, or when it was recorded
     */
    public record Open(
            UUID id,
            ItemEventName name,
            String itemVersion,
            ItemEventState state,
            @Nullable ReviewRequestReason reason,
            Instant occurredAt,
            Instant decidedAt) {}

    /**
     * When the quiet window of these occasions closes: one window after the newest joined, and at most one cap after
     * the first joined. An occasion joins when it first waits in the window; one recorded or waiting for another reason
     * joins now.
     */
    public Instant windowCloses(ItemKind kind, List<Open> window) {
        Instant now = clock.instant();
        Instant first = now;
        Instant last = null;
        for (var event : window) {
            Instant joined = inWindow(event) ? event.decidedAt() : now;
            if (joined.isBefore(first)) first = joined;
            if (last == null || joined.isAfter(last)) last = joined;
        }
        if (last == null) return now;
        var closes = last.plus(quietWindow(kind));
        var cap = first.plus(quietWindowCap(kind));
        return closes.isBefore(cap) ? closes : cap;
    }

    private static boolean inWindow(Open event) {
        return event.state() == ItemEventState.WAITING
                && (event.reason() == ReviewRequestReason.QUIET_WINDOW
                        || event.reason() == ReviewRequestReason.REVIEW_IN_PROGRESS);
    }

    /**
     * Holds the occasions as waiting for {@code reason} until {@code until}, when the quiet window closer offers them
     * again. An occasion that already waits in the window keeps the moment it joined.
     */
    public void hold(long workspaceId, long itemId, List<Open> events, ReviewRequestReason reason, Instant until) {
        if (reason != ReviewRequestReason.QUIET_WINDOW && reason != ReviewRequestReason.REVIEW_IN_PROGRESS)
            throw new IllegalArgumentException("Only a quiet window or an earlier review holds an occasion");
        var ids = events.stream().map(Open::id).toList();
        if (repository.hold(workspaceId, itemId, ids, reason.name(), clock.instant(), until) != ids.size())
            throw new IllegalStateException("An occasion changed while its item was locked");
        if (evaluation != null) {
            for (Open event : events) {
                if (event.reason() != reason)
                    evaluation.record(new EvaluationObservations.Silence(workspaceId, event.id(), reason));
            }
        }
    }

    /** How long a quiet window stays open after its newest occasion. */
    public Duration quietWindow(ItemKind kind) {
        return properties.quietWindowFor(kind);
    }

    /** The longest an item's quiet window stays open, counted from its first occasion. */
    public Duration quietWindowCap(ItemKind kind) {
        return properties.quietWindowCapFor(kind);
    }

    /**
     * What an unresolved occasion retained, read once to complete it: its record until its expiry, an
     * {@link ItemEventInput#unretained} statement after it, or null when it retained nothing.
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
     * another occasion of the same name already holds is withheld as a duplicate version.
     *
     * @param evidence the occasion's retained evidence completed with what the version adds, or an
     *     {@link ItemEventInput#unretained} statement when the source cannot complete it; it never introduces evidence
     *     the occasion did not retain
     * @return whether the occasion now holds the version
     */
    public boolean pin(long workspaceId, long itemId, Unresolved event, String itemVersion, @Nullable String evidence) {
        if (evidence != null && !ItemEventInput.fits(evidence))
            throw new IllegalArgumentException("Invalid item event evidence");
        if (repository.existsByWorkspaceIdAndItemIdAndNameAndItemVersion(
                workspaceId, itemId, event.name().value(), itemVersion)) {
            if (OccasionSettlement.next(
                                    event.state(),
                                    OccasionSettlement.Role.NEWEST,
                                    OccasionSettlement.Outcome.DUPLICATE,
                                    null)
                            .orElse(null)
                    instanceof OccasionSettlement.Next.Decide duplicate)
                decide(workspaceId, event.id(), event.state(), duplicate.state(), duplicate.reason());
            observeSource(workspaceId, itemId, event.name());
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
     * The evidence of exactly this pinned occasion of this item. Its record is readable only before its expiry; any
     * other occasion states why it has none, never with a current record in its place.
     */
    @Transactional(readOnly = true)
    public RetainedEvidence evidence(long workspaceId, long itemId, UUID eventId) {
        var row = repository.findEvidence(workspaceId, itemId, eventId).orElse(null);
        if (row == null || row.getItemVersion() == null) return RetainedEvidence.missing(RetainedEvidence.UNKNOWN);
        // A follow-up keeps no record of its own: it reads its review's occasion, under that occasion's own expiry.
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

    /** The source key of a follow-up occasion ({@link ItemEventName#carried}) that a review's own occasion asked for. */
    public static String carriedFrom(UUID occasion) {
        return CARRIED_FROM + occasion;
    }

    private static final String CARRIED_FROM = "carried-from:";

    private static @Nullable UUID carriedFrom(ItemEventRepository.EvidenceRow row) {
        var key = row.getSourceKey();
        if (!row.getName().endsWith(".carried") || key == null || !key.startsWith(CARRIED_FROM)) return null;
        return UUID.fromString(key.substring(CARRIED_FROM.length()));
    }

    private RetainedEvidence retained(ItemEventRepository.EvidenceRow row) {
        var unretained = row.getUnretained();
        if (unretained != null) return RetainedEvidence.missing(unretained);
        var expiresAt = row.getEvidenceExpiresAt();
        var record = row.getEvidence();
        if (record == null || expiresAt == null || !expiresAt.isAfter(clock.instant()))
            return RetainedEvidence.missing(ItemEventInput.EXPIRED);
        return new RetainedEvidence(record, null, expiresAt, row.getItemVersion());
    }

    /**
     * The evidence of one occasion: its record with the instant it may no longer be read, or the reason it has none.
     *
     * @param unretained {@link #NOT_RETAINED} for an occasion recorded without evidence, {@link #UNKNOWN} for no such
     *     pinned occasion, or the {@link ItemEventInput#unretained} reason that core or its source stated
     * @param itemVersion the version that the ledger pinned for the occasion whose record this is, null while the
     *     occasion is pending; a record that names another version is corrupt
     */
    public record RetainedEvidence(
            @Nullable String record,
            @Nullable String unretained,
            @Nullable Instant expiresAt,
            @Nullable String itemVersion) {
        public static final String NOT_RETAINED = "NOT_RETAINED";
        public static final String UNKNOWN = "UNKNOWN";

        public RetainedEvidence {
            if ((record == null) == (unretained == null) || (record == null) != (expiresAt == null))
                throw new IllegalArgumentException("Invalid retained evidence");
        }

        static RetainedEvidence missing(String reason) {
            return new RetainedEvidence(null, reason, null, null);
        }
    }

    /** States that every occasion on an item no longer in the workspace's source keeps no record. */
    public void forgetEvidence(long workspaceId, long itemId) {
        repository.forgetItemEvidence(workspaceId, itemId, ItemEventInput.REMOVED);
    }

    private void observeSource(long workspaceId, long itemId, ItemEventName name) {
        if (name.value().startsWith("scm.")) publisher.publishEvent(new ItemSourceObserved(workspaceId, itemId));
    }

    public boolean decide(
            long workspaceId,
            UUID eventId,
            ItemEventState from,
            ItemEventState to,
            @Nullable ReviewRequestReason reason) {
        if (from.isTerminal()) return false;
        if ((to == ItemEventState.WAITING || to == ItemEventState.WITHHELD || to == ItemEventState.EXPIRED)
                && reason == null) throw new IllegalArgumentException("Event decision requires a reason");
        Instant now = clock.instant();
        boolean decided = repository.decide(
                        workspaceId,
                        eventId,
                        new ItemEventRepository.Decision(
                                from,
                                to,
                                reason,
                                now,
                                to == ItemEventState.WAITING ? now.plus(properties.pendingRetryAfter()) : null))
                == 1;
        if (decided && evaluation != null && reason != null && to != ItemEventState.STARTED)
            evaluation.record(new EvaluationObservations.Silence(workspaceId, eventId, reason));
        return decided;
    }
}
