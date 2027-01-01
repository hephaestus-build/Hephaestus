package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import de.tum.cit.aet.hephaestus.reviews.spi.SessionTimers;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class SessionTimerService implements SessionTimers {
    private final SessionMomentRepository moments;

    @Override
    public UUID agree(
            long workspaceId,
            long connection,
            long item,
            @Nullable Long person,
            UUID instruction,
            String cause,
            Instant due,
            @Nullable String event) {
        return moments.save(AgreedMoment.session(workspaceId, connection, item, person, instruction, cause, due, event))
                .getId();
    }

    @Override
    public List<UUID> matching(long workspaceId, long connection, long item, String event) {
        return moments.matching(workspaceId, connection, item, event);
    }

    @Override
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("Lists workspace IDs before SessionMoments binds each workspace to advance its due timers")
    public List<Long> workspaces(Instant now) {
        return moments.workspaces(now);
    }

    @Override
    public List<UUID> due(long workspaceId, Instant now) {
        return moments.due(workspaceId, now);
    }

    @Override
    public void observe(
            long workspaceId,
            UUID id,
            long connection,
            long item,
            String cause,
            String event,
            Instant at,
            Instant now,
            Predicate<Wake> deliver) {
        moments.lock(workspaceId, id)
                .filter(m -> Objects.equals(m.getItemId(), item) && Objects.equals(m.getConnectionId(), connection))
                .filter(m -> m.observe(cause, event, at, now))
                .ifPresent(m -> wake(m, deliver));
    }

    @Override
    public void timeout(long workspaceId, UUID id, Instant now, Predicate<Wake> deliver) {
        moments.lock(workspaceId, id).filter(m -> m.timeout(now)).ifPresent(m -> wake(m, deliver));
    }

    private static void wake(AgreedMoment moment, Predicate<Wake> deliver) {
        var wake = new Wake(
                moment.getWorkspaceId(),
                Objects.requireNonNull(moment.getItemId()),
                moment.getAccountId(),
                UUID.fromString(Objects.requireNonNull(moment.getStep())),
                Objects.requireNonNull(moment.getReachedBy()));
        if (deliver.test(wake)) moment.acknowledge();
    }

    @Override
    public UUID schedule(long workspaceId, String cause, Instant due) {
        return moments.save(new AgreedMoment(workspaceId, null, "session", cause, due))
                .getId();
    }

    @Override
    public void move(long workspaceId, UUID id, String cause, Instant due) {
        moments.deadline(workspaceId, id).orElseThrow().move(cause, due);
    }

    @Override
    public Optional<Deadline> deadline(long workspaceId, UUID id) {
        return moments.deadline(workspaceId, id).map(SessionTimerService::asDeadline);
    }

    @Override
    public List<Deadline> elapsed(long workspaceId, Instant now) {
        return moments.elapsed(workspaceId, now).stream()
                .map(SessionTimerService::asDeadline)
                .toList();
    }

    private static Deadline asDeadline(AgreedMoment row) {
        return new Deadline(row.getId(), row.getDueAt(), row.getCause());
    }

    @Override
    public boolean cancel(long workspaceId, UUID id, @Nullable Instant dueBy) {
        return moments.cancel(workspaceId, id, dueBy) == 1;
    }
}
