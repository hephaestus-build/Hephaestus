package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SessionTimers;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class QuietTimes {
    private final PersonQuietRepository people;
    private final SessionTimers timers;

    void change(long workspaceId, long person, String cause, @Nullable Instant until) {
        var row = people.lock(workspaceId, person);
        if (until == null) {
            row.ifPresent(q -> timers.cancel(workspaceId, q.getMomentId(), null));
        } else if (row.isEmpty()) {
            people.save(new PersonQuiet(workspaceId, person, timers.schedule(workspaceId, cause, until)));
        } else {
            timers.move(workspaceId, row.orElseThrow().getMomentId(), cause, until);
        }
    }

    /** The timer delete checks the deadline again. Its foreign key removes only the quiet time that owns it. */
    boolean end(ItemPlans.Over over, Instant now) {
        return people.lock(over.workspaceId(), over.person())
                .map(row -> timers.cancel(over.workspaceId(), row.getMomentId(), now))
                .orElse(false);
    }

    List<Long> workspacesWithQuietOver(Instant now) {
        return people.workspacesWithQuietOver(now);
    }

    List<ItemPlans.Over> over(long workspaceId, Instant now) {
        var elapsed = timers.elapsed(workspaceId, now).stream()
                .collect(Collectors.toMap(SessionTimers.Deadline::id, row -> row));
        if (elapsed.isEmpty()) return List.of();
        return people.over(workspaceId, elapsed.keySet()).stream()
                .map(row -> {
                    var timer = Objects.requireNonNull(elapsed.get(row.getMomentId()));
                    return new ItemPlans.Over(workspaceId, row.getId().accountId(), timer.due(), timer.cause());
                })
                .toList();
    }

    @Nullable
    Instant until(long workspaceId, long person, Instant now) {
        return people.moment(workspaceId, person)
                .flatMap(id -> timers.deadline(workspaceId, id))
                .map(SessionTimers.Deadline::due)
                .filter(due -> due.isAfter(now))
                .orElse(null);
    }
}
