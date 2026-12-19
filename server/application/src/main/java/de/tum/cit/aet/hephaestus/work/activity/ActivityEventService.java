package de.tum.cit.aet.hephaestus.work.activity;

import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.activity.metrics.ActivityMetrics;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityRecorder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.annotation.Observed;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records activity from authenticated provider events; performs no caller authorization.
 * Cross-module callers use {@link ActivityRecorder}, not controllers.
 */
@Slf4j
@Service
public class ActivityEventService implements ActivityRecorder {

    private final ActivityEventRepository eventRepository;
    private final ActivityPersonWriteAdmission admission;
    private final WorkspaceSummaryQuery workspaceQueries;
    private final Counter eventsRecordedCounter;
    private final Counter eventsDuplicateCounter;
    private final Counter eventsFailedCounter;
    private final MeterRegistry meterRegistry;

    private final ConcurrentHashMap<ActivityEventType, Timer> eventTypeTimers = new ConcurrentHashMap<>();

    public ActivityEventService(
            ActivityEventRepository eventRepository,
            WorkspaceSummaryQuery workspaceQueries,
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
                .description("Number of activity events that failed to record after retries")
                .register(meterRegistry);
        this.meterRegistry = meterRegistry;
    }

    /** One admission set avoids lock-order inversions when a batch includes multiple people. */
    @Transactional
    public int backfillCommitActors(Long repositoryId) {
        var candidates = eventRepository.unresolvedCommitAuthors(repositoryId);
        if (candidates.isEmpty()) return 0;
        var admitted = admission.holdActors(candidates);
        int updated = 0;
        // Bound SQL bind parameters without releasing any of the batch's native transaction locks.
        for (int first = 0; first < admitted.size(); first += 1000) {
            updated += eventRepository.backfillCommitActors(
                    repositoryId, admitted.subList(first, Math.min(first + 1000, admitted.size())));
        }
        return updated;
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
     * @return false for a duplicate event key or missing workspace; true when inserted
     */
    @Override
    @Transactional
    @Observed(name = "activity.record", contextualName = "record-activity-event")
    public boolean record(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable User actor,
            @Nullable Repository repository,
            ActivityTargetType targetType,
            Long targetId) {
        return persist(workspaceId, eventType, occurredAt, actor, repository, targetType, targetId, null);
    }

    /**
     * Records the activity of one provider event. A {@code sourceKey}, the event's own identity, keys the row in place
     * of {@code occurredAt}, so a redelivery that names a later stored time is still the same row.
     *
     * @return false for a duplicate event key or missing workspace; true when inserted
     */
    @Transactional
    public boolean record(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable User actor,
            @Nullable Repository repository,
            ActivityTargetType targetType,
            Long targetId,
            @Nullable String sourceKey) {
        return persist(workspaceId, eventType, occurredAt, actor, repository, targetType, targetId, sourceKey);
    }

    private boolean persist(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable User actor,
            @Nullable Repository repository,
            ActivityTargetType targetType,
            Long targetId,
            @Nullable String sourceKey) {
        if (actor != null && !admission.hold(actor)) return false;
        if (!workspaceQueries.exists(workspaceId)) {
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
        if (eventType == ActivityEventType.REVIEW_COMMENT_CREATED) {
            eventRepository.deleteReplyOnlyReviewEvents(workspaceId, targetId);
        }
        String eventKey = sourceKey == null
                ? ActivityEvent.buildKey(eventType, targetId, occurredAt)
                : eventType.getValue() + ":" + targetId + ":" + sourceKey;

        // ON CONFLICT handles concurrent deliveries without a check-then-insert race.
        Timer eventTimer = getTimerForEventType(eventType);
        long startTime = System.nanoTime();
        int rowsInserted = eventRepository.insertIfAbsent(
                UUID.randomUUID(),
                eventKey,
                eventType.name(),
                occurredAt,
                actor != null ? actor.getId() : null,
                workspaceId,
                repository != null ? repository.getId() : null,
                targetType.getValue(),
                targetId);
        eventTimer.record(System.nanoTime() - startTime, TimeUnit.NANOSECONDS);

        if (rowsInserted == 0) {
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
                actor != null ? actor.getId() : null);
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

    /** Records deletions without actor or repository context; the target may be gone. */
    @Override
    @Transactional
    @Observed(name = "activity.record.deleted", contextualName = "record-deleted-activity-event")
    public boolean recordDeleted(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            ActivityTargetType targetType,
            Long targetId) {
        return persist(workspaceId, eventType, occurredAt, null, null, targetType, targetId, null);
    }
}
