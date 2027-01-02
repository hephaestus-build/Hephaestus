package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * The provider event inbox in PostgreSQL. A claim leases the oldest open event of a scope with {@code SKIP LOCKED}, on
 * the database clock, fenced by the event's lease epoch. A scope is one workspace and one
 * subject without its event token, so the events of one repository, connection, team or subscription run in order and
 * the scopes run side by side. An event that only removes has a scope of its own and is claimed in a suspended
 * workspace too, where every other event waits. Each statement runs in its caller's transaction, or in its own.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventStore {

    private static final TypeReference<Map<String, String>> TRACE_CONTEXT = new TypeReference<>() {};

    private final ProviderEventRepository events;
    private final ObjectMapper mapper;
    private final ProviderEventNotifications notifications;
    private final PersonDataCopyFence copyFence;
    private final ProviderEventSubjects subjects;
    private final WorkspaceLocks workspaces;
    private final InboxOwners owners;

    public ProviderEventStore(
            ProviderEventRepository events,
            ObjectMapper mapper,
            ProviderEventNotifications notifications,
            PersonDataCopyFence copyFence,
            ProviderEventSubjects subjects,
            WorkspaceLocks workspaces,
            InboxOwners owners) {
        this.owners = owners;
        this.subjects = subjects;
        this.workspaces = workspaces;
        this.events = events;
        this.mapper = mapper;
        this.notifications = notifications;
        this.copyFence = copyFence;
    }

    /**
     * A leased event: what the handler reads, and the epoch that fences its outcome. {@code attempt} counts its claims, also the ones that failed for an operational reason;
     * {@code failures} counts only the failed attempts that spend the retry budget.
     */
    public record Claimed(
            long id,
            @Nullable Long workspaceId,
            ProviderEvent event,
            int attempt,
            int failures,
            int leaseEpoch,
            @Nullable Instant transientSince) {}

    /** An event whose lease expired; {@code dead} when that used its last attempt. */
    public record Reaped(long id, @Nullable Long workspaceId, String subject, int attempt, boolean dead) {}

    /** Why a leased event goes back to the inbox; it decides the failure budget and the transient window. */
    public enum RetryKind {
        TRANSIENT,
        UNKNOWN,
        BUSY
    }

    /** A failed event, as the API shows it; {@code earliestRetryAt} only while a provider limit holds. */
    public record FailedEvent(
            long id,
            @Nullable Long workspaceId,
            IntegrationKind provider,
            String errorClass,
            Instant receivedAt,
            Instant failedAt,
            @Nullable Instant replayedAt,
            @Nullable Long replayedBy,
            @Nullable Instant earliestRetryAt,
            @Nullable Closure closure) {}

    /** Why and when someone closed a failed event. An erasure removes the account. */
    public record Closure(
            Instant at,
            FailedEventCloseReason reason,
            @Nullable Long by) {}

    /**
     * Stores each arrival once: a delivery that a provider sends again finds its row and adds none. The notification
     * reaches the claimers when the caller's transaction commits.
     *
     * @return the number of new rows
     */
    @Transactional
    @WorkspaceAgnostic(
            "The receiver stores one row for each workspace that the delivery reaches, and installation rows")
    public int store(List<Arrival> arrivals) {
        int stored = 0;
        for (Arrival arrival : arrivals) {
            var key = subjects.parse(arrival.subject()).map(EventTypeKey::handlerKey);
            stored += owners.inTransaction(arrival.workspaceId(), () -> events.store(row(arrival, key.orElse(null))));
        }
        if (stored > 0) {
            notifications.queuedAfterCommit();
        }
        return stored;
    }

    /** Bounds each later statement of the caller's transaction, so a blocked database fails it instead of holding it. */
    @Transactional
    @WorkspaceAgnostic("Sets a bound of the current transaction; it reads no table")
    public void boundStatements(Duration timeout) {
        events.boundStatements(timeout.toMillis() + "ms");
    }

    /**
     * What the slots of one server allow next. {@code allowance} is the share of one workspace. {@code fullProvider}
     * holds every slot but the reserved one, or is empty. {@code previous} is the last provider of a server with a
     * single slot. {@code served} names the workspaces that had their turn in this round, by provider.
     */
    public record Turn(
            int allowance, String fullProvider, Optional<String> previous, Map<String, Set<String>> served) {}

    public record Assignment(String provider, Claimed event, boolean newRound) {}

    /**
     * A claim can encounter a backlog of old rows or subjects written by a newer parser. Limit the work in one
     * transaction. Only the queue position survives a full batch, and only on this server. The scope check always
     * considers every older event, including those before this position.
     */
    static final class Scan {
        private static final int LIMIT = 16;
        private final List<Long> skipped = new ArrayList<>();
        private Instant afterTime = Instant.EPOCH;
        private long afterId;

        void nextClaim() {
            if (skipped.size() < LIMIT) {
                afterTime = Instant.EPOCH;
                afterId = 0;
            }
            skipped.clear();
        }

        private void skip(ProviderEventRepository.ClaimedRow row) {
            skipped.add(row.getId());
            if (skipped.size() == LIMIT) {
                afterTime = row.getAvailableAt();
                afterId = row.getId();
            }
        }
    }

    /**
     * The caller supplies the routes it can handle. Handlers can write to this store without loading the dispatcher.
     * The claim lock covers selection and the lease write. The handler keeps its slot after the lock is released.
     * Each scope waits for its oldest open event. Only an event that only removes can run in a suspended workspace.
     */
    @Transactional(timeout = 5)
    @WorkspaceAgnostic(
            "One due event and its lease epoch for an active workspace, an event of a suspended workspace that only removes or the installation. The reservation checks only whether another provider is connected.")
    public Optional<Assignment> claim(Duration lease, List<EventTypeKey> handlers, Turn turn, Scan scan) {
        var providers = handlers.stream()
                .map(EventTypeKey::kind)
                .distinct()
                .map(IntegrationKind::path)
                .toList();
        if (providers.isEmpty()) return Optional.empty();
        var keys = handlers.stream().map(EventTypeKey::handlerKey).toList();
        var selection =
                new Selection(owners, events, mapper, lease.toSeconds(), turn.allowance(), subjects, keys, scan);
        var served = turn.served();
        if (turn.previous().isEmpty()) {
            var turns = served.values().stream().flatMap(Set::stream).toArray(String[]::new);
            return selection.pick(providers, turn.fullProvider(), turns);
        }
        // A single slot rotates providers and gives each ready workspace a turn within its provider.
        var ordered = providers.stream().sorted().toList();
        int last = ordered.indexOf(turn.previous().orElseThrow());
        for (int i = 1; i <= ordered.size(); i++) {
            String provider = ordered.get((last + i) % ordered.size());
            var next = selection.pick(
                    List.of(provider),
                    "",
                    served.getOrDefault(provider, Set.of()).toArray(String[]::new));
            if (next.isPresent()) return next;
        }
        return Optional.empty();
    }

    private record Selection(
            InboxOwners owners,
            ProviderEventRepository events,
            ObjectMapper mapper,
            long leaseSeconds,
            int allowance,
            ProviderEventSubjects subjects,
            List<String> keys,
            Scan scan) {
        private Optional<Assignment> pick(List<String> providers, String fullProvider, String[] served) {
            if (served.length > 0) {
                var next = eligible(providers, fullProvider, false, served);
                if (next.isPresent()) return next.map(event -> assignment(event, false));
            }
            // Start another round before lending spare slots to workspaces already at their share.
            var row = eligible(providers, fullProvider, false, new String[0]);
            if (row.isEmpty()) row = eligible(providers, fullProvider, true, new String[0]);
            return row.map(event -> assignment(event, true));
        }

        private Optional<ProviderEventRepository.ClaimedRow> eligible(
                List<String> providers, String fullProvider, boolean relax, String[] served) {
            while (scan.skipped.size() < Scan.LIMIT) {
                var next = events.claim(new ProviderEventRepository.ClaimSearch(
                        leaseSeconds,
                        providers.toArray(String[]::new),
                        fullProvider,
                        allowance,
                        relax,
                        served,
                        keys.toArray(String[]::new),
                        scan.skipped.toArray(Long[]::new),
                        scan.afterTime,
                        scan.afterId));
                if (next.isEmpty()) return Optional.empty();
                var key = next.orElseThrow();
                var resolved = owners.inTransaction(key.getWorkspaceId(), () -> {
                    var row = events.claimed(key.getId(), key.getLeaseEpoch(), key.getWorkspaceId())
                            .orElseThrow();
                    if (resolveHandler(row)) return Optional.of(row);
                    // A local parser may understand only some subjects of a newer handler. Other scopes can run.
                    scan.skip(row);
                    return Optional.<ProviderEventRepository.ClaimedRow>empty();
                });
                if (resolved.isPresent()) return resolved;
            }
            return Optional.empty();
        }

        /** A server from before the migration can still write an unmarked row during the first upgrade. */
        private boolean resolveHandler(ProviderEventRepository.ClaimedRow row) {
            var parsed = subjects.parse(row.getSubject()).map(EventTypeKey::handlerKey);
            String stored = row.getHandlerKey();
            if (stored != null) {
                if (parsed.filter(stored::equals).isPresent()) return true;
                events.release(row.getId(), row.getLeaseEpoch());
                return false;
            }
            // The consumer captures an unparseable old subject through the normal permanent-failure path.
            if (parsed.isEmpty()) return true;
            String route = parsed.orElseThrow();
            boolean supported = keys.contains(route);
            return events.resolveHandler(row.getId(), row.getLeaseEpoch(), route, supported) == 1 && supported;
        }

        private Assignment assignment(ProviderEventRepository.ClaimedRow row, boolean newRound) {
            String sender = row.getSender();
            String trace = row.getTraceContext();
            var details = new ProviderEvent.Details(
                    row.getServerId(),
                    row.getSourceServerUrl(),
                    sender == null ? null : mapper.readValue(sender, ProviderEvent.Sender.class),
                    List.of(row.getAbout()),
                    trace == null ? Map.of() : mapper.readValue(trace, TRACE_CONTEXT),
                    row.getConnectionId());
            return new Assignment(
                    row.getProvider(),
                    new Claimed(
                            row.getId(),
                            row.getWorkspaceId(),
                            new ProviderEvent(row.getSubject(), details, row.getPayload(), row.getReceivedAt()),
                            row.getAttempt(),
                            row.getFailures(),
                            row.getLeaseEpoch(),
                            row.getTransientSince()),
                    newRound);
        }
    }

    /**
     * Ends a leased event as handled and empties its payload. False when its lease was taken back meanwhile, or when its
     * workspace or connection is paused: a handler can look for the connection, find none because of the pause, and return with nothing
     * written.
     */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean complete(long id, int leaseEpoch) {
        return changed(events.complete(id, leaseEpoch, null));
    }

    /** {@link #complete} for a message to Hephaestus that got no answer. */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean completeUnanswered(long id, int leaseEpoch, Unanswered reason) {
        return changed(events.complete(id, leaseEpoch, reason.name()));
    }

    /**
     * Returns a leased event to its scope's head, due after {@code delay}. In a suspended workspace it also clears the
     * transient window: the event waits for the resume, and its next transient failure starts a new window.
     */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean retry(long id, int leaseEpoch, Duration delay, RetryKind kind) {
        return events.retry(
                        id, leaseEpoch, delay.toMillis() / 1000.0, kind == RetryKind.UNKNOWN, kind == RetryKind.BUSY)
                == 1;
    }

    /**
     * Ends a leased event as a failed event. It keeps its payload, so a replay needs nothing else, and a replay before
     * {@code wait} ends waits for the rest of it.
     */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean dead(long id, int leaseEpoch, String errorClass, Duration wait) {
        return changed(events.dead(
                id,
                leaseEpoch,
                errorClass.length() <= 255 ? errorClass : errorClass.substring(0, 255),
                wait.toMillis() / 1000.0));
    }

    /** Extends a matching lease without waiting on a write fence; false when the row is locked or the lease changed. */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean renew(long id, int leaseEpoch, Duration lease) {
        return events.renew(id, leaseEpoch, lease.toSeconds()) == 1;
    }

    /**
     * Gives back a lease without an outcome; the attempt does not count. An event that now waits for the resume of its
     * workspace waits for no lock, so its lock wait ends.
     */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean release(long id, int leaseEpoch) {
        return changed(events.release(id, leaseEpoch));
    }

    /**
     * Gives back a leased event that failed while the provider refuses the credential of its connection or suspends the
     * access; the attempt does not count. The claim passes over it until the provider accepts requests again or the
     * connection ends. False when the provider does neither.
     */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public boolean waitForCredential(long id, int leaseEpoch) {
        return changed(events.waitForCredential(id, leaseEpoch));
    }

    private boolean changed(int rows) {
        if (rows != 0) notifications.outcomeAfterCommit();
        return rows == 1;
    }

    /**
     * Takes back expired leases, also when a server could not record the outcome. An event that used its attempts
     * becomes a failed event, so an event that stops each server that handles it cannot stop them all in turn.
     *
     * @return the events taken back
     */
    @Transactional
    @WorkspaceAgnostic("The reaper takes back the expired leases of every workspace")
    public List<Reaped> reapExpired(int maxAttempts) {
        return events.reapExpired(maxAttempts).stream()
                .map(row -> new Reaped(
                        row.getId(),
                        row.getWorkspaceId(),
                        row.getSubject(),
                        row.getAttempt(),
                        row.getState() == ProviderEventState.DEAD))
                .toList();
    }

    /**
     * Records a handler step in the caller's transaction; false when an earlier attempt committed it. The transaction
     * holds the workspace first and the event after it, as a purge does. A workspace or a
     * connection that was paused after the claim refuses the step.
     */
    @Transactional
    @WorkspaceAgnostic("The event id identifies the claimed row")
    public boolean claimStep(long eventId, int leaseEpoch, String step) {
        hold(copyFence);
        var event = events.origin(eventId);
        if (event.isPresent()) {
            if (event.get().getConnectionPaused() && !event.get().getOnlyRemoves())
                throw new ProviderEventPausedException();
            // A sync saves the workspace row often, and a stronger lock would send the event back each time.
            switch (workspaces.tryHoldKey(event.get().getWorkspaceId())) {
                case ACTIVE -> {}
                case INACTIVE -> {
                    if (!event.get().getOnlyRemoves()) throw new ProviderEventPausedException();
                }
                case BUSY -> throw new ProviderEventBusyException(ProviderEventBusyException.Reason.WORKSPACE_ROW);
            }
        }
        checkLease(events.readLease(eventId), leaseEpoch);
        return events.claimStep(eventId, step) == 1;
    }

    /** Fences writes that use natural keys rather than a named delivery step, in the same transaction. */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public void fenceStep(long eventId, int leaseEpoch) {
        hold(copyFence);
        checkLease(events.lockLease(eventId), leaseEpoch);
    }

    static void hold(PersonDataCopyFence copyFence) {
        // A caller can already hold a domain lock. Never wait on erasure while holding that lock: roll back,
        // then the consumer checks the lease in a fresh transaction after erasure releases its copy fence.
        if (!copyFence.tryHoldForCapture()) {
            throw new ProviderEventBusyException(ProviderEventBusyException.Reason.ERASURE);
        }
    }

    /** Checks an outcome after the handler transaction ended, before retrying or recording a drop. */
    @Transactional
    @WorkspaceAgnostic("The event id and its lease epoch identify the claimed row")
    public void assertLease(long eventId, int leaseEpoch) {
        checkLease(events.awaitLease(eventId), leaseEpoch);
    }

    private static void checkLease(Optional<? extends ProviderEventRepository.LeaseRow> candidate, int leaseEpoch) {
        var row = candidate.orElseThrow(
                () -> new ProviderEventFenceException(ProviderEventFenceException.Reason.ERASED_DURING_PROCESSING));
        if (row.getState() != ProviderEventState.LEASED || row.getLeaseEpoch() != leaseEpoch) {
            throw new ProviderEventFenceException(ProviderEventFenceException.Reason.LEASE_LOST);
        }
        if (row instanceof ProviderEventRepository.LeaseAttemptRow attempted && !attempted.getAcquired()) {
            throw new ProviderEventBusyException(ProviderEventBusyException.Reason.LEASE_ROW);
        }
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The event id identifies the claimed row")
    public boolean hasStep(long eventId, String step) {
        return events.hasStep(eventId, step);
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The event id identifies the claimed row")
    public boolean isOlderThan(long eventId, Duration age) {
        return events.isOlderThan(eventId, age.toSeconds());
    }

    /** How many events waited too long, by what they waited for. */
    record Expired(int credential, int resume) {}

    /** Deletes the events that arrived or were replayed before {@code before} and still wait. */
    @WorkspaceAgnostic("Visits the owners of the waiting events in separate transactions")
    public Expired deleteWaiting(Instant before) {
        int[] counts = {0, 0};
        owners.retain(() -> {
            counts[0] += events.deleteWaitingForCredential(before);
            counts[1] += events.deleteWaitingForResume(before);
        });
        return new Expired(counts[0], counts[1]);
    }

    /** Deletes the handled events that ended before {@code doneBefore}, and the dead ones before {@code deadBefore}. */
    @WorkspaceAgnostic("Visits the owners of the ended events in separate transactions")
    public int deleteEnded(Instant doneBefore, Instant deadBefore) {
        int[] count = {0};
        owners.retain(() -> count[0] += events.deleteEnded(doneBefore, deadBefore));
        return count[0];
    }

    /** Deletes the events of one workspace, in the caller's transaction; their steps go with them. */
    @Transactional
    public int deleteWorkspace(long workspaceId) {
        if (ProviderEventDispatch.isHandling()) hold(copyFence);
        List<ProviderEventRepository.ErasedRow> erased = events.deleteWorkspace(workspaceId);
        ProviderEventDispatch.erasedByHandler(erased);
        return erased.size();
    }

    /** The failed events of one workspace, or of the installation when {@code workspaceId} is null, after {@code idAfter}. */
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The workspace is bound explicitly; null selects only installation rows")
    public List<FailedEvent> failedEvents(@Nullable Long workspaceId, boolean closed, long idAfter, int limit) {
        return events.failedEvents(workspaceId, closed, idAfter, limit).stream()
                .map(ProviderEventStore::failedEvent)
                .toList();
    }

    /**
     * Queues a failed event again, as its first attempt. The steps it committed stay, so its handler skips them. A
     * provider limit that still holds delays that attempt.
     *
     * @return the replayed event, or empty when no failed event of that workspace has the id
     */
    @Transactional
    @WorkspaceAgnostic("The workspace is bound explicitly; null selects only installation rows")
    public Optional<FailedEvent> replay(@Nullable Long workspaceId, long id, long actor) {
        Optional<FailedEvent> replayed = events.replay(workspaceId, id, actor).map(ProviderEventStore::failedEvent);
        replayed.ifPresent(ignored -> notifications.queuedAfterCommit());
        return replayed;
    }

    /** Closes a failed event that nobody will replay. Empty when no failed event of that workspace has the id. */
    @Transactional
    public Optional<FailedEvent> close(long workspaceId, long id, FailedEventCloseReason reason, long actor) {
        return events.close(workspaceId, id, reason.name(), actor).map(ProviderEventStore::failedEvent);
    }

    /** Puts a closed event back in the list. Empty when no failed event of that workspace has the id. */
    @Transactional
    public Optional<FailedEvent> reopen(long workspaceId, long id) {
        return events.close(workspaceId, id, null, null).map(ProviderEventStore::failedEvent);
    }

    ProviderEventRepository.NewEvent row(Arrival arrival, @Nullable String handlerKey) {
        return new ProviderEventRepository.NewEvent(
                arrival.workspaceId(),
                arrival.provider().path(),
                arrival.subject(),
                handlerKey,
                scopeKey(arrival),
                arrival.deliveryKey(),
                arrival.details().serverId(),
                arrival.details().sourceServerUrl(),
                arrival.details().connectionId(),
                arrival.details().sender() == null
                        ? null
                        : mapper.writeValueAsString(arrival.details().sender()),
                arrival.details().about().toArray(String[]::new),
                arrival.details().traceContext().isEmpty()
                        ? null
                        : mapper.writeValueAsString(arrival.details().traceContext()),
                arrival.payload());
    }

    /**
     * One workspace and one subject without its event token. The events that only remove have a scope of their own,
     * with {@code removal} in place of that token: an older event of the same subject, such as a channel rename, waits
     * for the resume of a suspended workspace and must not hold them. The claim knows them by this scope.
     * The events about the installations of a tool share one scope, because one of them can name several accounts.
     */
    private static String scopeKey(Arrival arrival) {
        Long workspaceId = arrival.workspaceId();
        String subject = arrival.subject();
        if (workspaceId == null) return "installation:" + subject.substring(0, subject.indexOf('.')) + ".?.?";
        int lastDot = subject.lastIndexOf('.');
        if (arrival.onlyRemoves()) return workspaceId + ":" + subject.substring(0, lastDot + 1) + "removal";
        return workspaceId + ":" + (lastDot > 0 ? subject.substring(0, lastDot) : subject);
    }

    private static FailedEvent failedEvent(ProviderEventRepository.FailedEventRow row) {
        Instant closedAt = row.getClosedAt();
        String reason = row.getCloseReason();
        return new FailedEvent(
                row.getId(),
                row.getWorkspaceId(),
                ProviderEventKindConverter.read(row.getProvider()),
                row.getErrorClass(),
                row.getReceivedAt(),
                row.getFailedAt(),
                row.getReplayedAt(),
                row.getReplayedBy(),
                row.getEarliestRetryAt(),
                closedAt == null || reason == null
                        ? null
                        : new Closure(closedAt, FailedEventCloseReason.valueOf(reason), row.getClosedBy()));
    }
}
