package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.work.activity.metrics.ActivityMetrics;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Records activity from authenticated provider events; performs no caller authorization.
 */
@Slf4j
@Service
public class ActivityEventService {

    private final ActivityEventRepository eventRepository;
    private final ActivityPersonWriteAdmission admission;
    private final Workspaces workspaceQueries;
    private final Counter eventsRecordedCounter;
    private final Counter eventsDuplicateCounter;
    private final Counter eventsFailedCounter;
    private final MeterRegistry meterRegistry;

    private final ConcurrentHashMap<ActivityEventType, Timer> eventTypeTimers = new ConcurrentHashMap<>();

    public ActivityEventService(
            ActivityEventRepository eventRepository,
            Workspaces workspaceQueries,
            MeterRegistry meterRegistry,
            ActivityPersonWriteAdmission admission) {
        this.eventRepository = eventRepository;
        this.admission = admission;
        this.workspaceQueries = workspaceQueries;
        this.eventsRecordedCounter = Counter.builder(ActivityMetrics.ACTIVITY_EVENTS_RECORDED)
                .description("Number of activity events recorded")
                .register(meterRegistry);
        this.eventsDuplicateCounter = Counter.builder(ActivityMetrics.ACTIVITY_EVENTS_DUPLICATE)
                .description("Number of duplicate activity events skipped")
                .register(meterRegistry);
        this.eventsFailedCounter = Counter.builder(ActivityMetrics.ACTIVITY_EVENTS_FAILED)
                .description(
                        "Number of activity events not recorded: the write failed, the workspace is missing, or it does not follow the repository")
                .register(meterRegistry);
        this.meterRegistry = meterRegistry;
    }

    private Timer getTimerForEventType(ActivityEventType eventType) {
        return eventTypeTimers.computeIfAbsent(
                eventType,
                type -> Timer.builder(ActivityMetrics.ACTIVITY_EVENTS_RECORD_DURATION_BY_TYPE)
                        .description("Time to persist activity event by type")
                        .tag("eventType", type.name())
                        .publishPercentiles(0.5, 0.95, 0.99)
                        .register(meterRegistry));
    }

    /**
     * Records the act of one provider event in the transaction of its change. A workspace that does not follow the
     * repository gets no act, and neither does an erased person. Any other failure rolls the change back too, so the
     * inbox or the sync handles it as a change that was not stored.
     *
     * @return true when inserted; false for a duplicate event key or an act that must not be recorded
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean record(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable Long actorId,
            @Nullable Long repositoryId,
            ActivityTargetType targetType,
            Long targetId) {
        var pending = capture(workspaceId, eventType, occurredAt, actorId, repositoryId, targetType, targetId);
        return pending != null && persist(pending);
    }

    record Pending(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable Long actorId,
            @Nullable Long repositoryId,
            ActivityTargetType targetType,
            Long targetId,
            ActivityOwnership.@Nullable Owner owner) {}

    // The delivery or job can leave its connection scope before the transaction commits.
    @Nullable
    Pending capture(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable Long actorId,
            @Nullable Long repositoryId,
            ActivityTargetType targetType,
            Long targetId) {
        try {
            var owner = repositoryId == null
                    ? null
                    : eventRepository.owner(workspaceId, repositoryId).orElse(null);
            if (repositoryId != null && owner == null) {
                eventsFailedCounter.increment();
                return null;
            }
            return new Pending(workspaceId, eventType, occurredAt, actorId, repositoryId, targetType, targetId, owner);
        } catch (RuntimeException failure) {
            eventsFailedCounter.increment();
            throw failure;
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onPending(Pending pending) {
        persist(pending);
    }

    private boolean persist(Pending pending) {
        try {
            return insert(pending);
        } catch (RuntimeException failure) {
            eventsFailedCounter.increment();
            throw failure;
        }
    }

    private boolean insert(Pending pending) {
        var workspaceId = pending.workspaceId();
        var eventType = pending.eventType();
        var occurredAt = pending.occurredAt();
        var actorId = pending.actorId();
        var repositoryId = pending.repositoryId();
        var targetId = pending.targetId();
        var owner = pending.owner();
        if (actorId != null && !admission.holdActor(actorId)) return false;
        if (workspaceQueries.find(workspaceId).isEmpty()) {
            eventsFailedCounter.increment();
            log.warn(
                    "Failed to record event, workspace not found: scopeId={}, eventType={}, targetId={}",
                    workspaceId,
                    eventType,
                    targetId);
            return false;
        }

        if (eventType == ActivityEventType.REVIEW_COMMENTED && eventRepository.isReplyOnlyReview(targetId)) {
            return false;
        }
        if (eventType == ActivityEventType.REVIEW_COMMENT_CREATED && repositoryId != null && owner != null) {
            eventRepository.deleteReplyOnlyReviewEvents(workspaceId, repositoryId, owner, targetId);
        }
        String eventKey = ActivityEvent.buildKey(eventType, targetId, occurredAt);

        // ON CONFLICT handles concurrent deliveries without a check-then-insert race.
        Timer eventTimer = getTimerForEventType(eventType);
        long startTime = System.nanoTime();
        int rowsInserted = eventRepository.insertIfAbsent(
                UUID.randomUUID(),
                eventKey,
                eventType.name(),
                occurredAt,
                actorId,
                workspaceId,
                repositoryId,
                pending.targetType().getValue(),
                targetId,
                owner);
        eventTimer.record(System.nanoTime() - startTime, TimeUnit.NANOSECONDS);

        if (rowsInserted == 0) {
            if (owner != null
                    && repositoryId != null
                    && eventRepository
                            .owner(workspaceId, repositoryId, owner.connectionId())
                            .filter(owner::equals)
                            .isEmpty()) {
                eventsFailedCounter.increment();
                return false;
            }
            eventsDuplicateCounter.increment();
            log.debug("Skipped duplicate event: eventKey={}", eventKey);
            return false;
        }

        eventsRecordedCounter.increment();

        // Per-event details stay at DEBUG; metrics and sync rollups report volume.
        log.debug(
                "Recorded activity event: eventType={}, targetId={}, scopeId={}, actorId={}",
                eventType,
                targetId,
                workspaceId,
                actorId);
        return true;
    }

    /** Withdraws every workspace's facts about a review that the mirror removed, in the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int withdrawReview(long reviewId) {
        return eventRepository.deleteTargetEvents(ActivityTargetType.REVIEW.getValue(), reviewId);
    }

    /**
     * Credits every workspace's facts about a comment to its corrected author, in the caller's transaction. They go when
     * the comment names nobody, or a person whose data is being erased.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int reattributeComment(ActivityTargetType target, long commentId, @Nullable Long authorId) {
        return authorId != null && admission.holdActor(authorId)
                ? eventRepository.moveTargetEvents(target.getValue(), commentId, authorId)
                : eventRepository.deleteTargetEvents(target.getValue(), commentId);
    }
}
