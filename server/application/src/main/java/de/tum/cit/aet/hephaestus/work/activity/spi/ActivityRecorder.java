package de.tum.cit.aet.hephaestus.work.activity.spi;

import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.ActivityTargetType;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Cross-module write API for the activity ledger; callers supply authenticated event context. */
public interface ActivityRecorder {
    /**
     * @see de.tum.cit.aet.hephaestus.work.activity.ActivityEventService#record(Long, ActivityEventType, Instant, User, Repository, ActivityTargetType, Long)
     */
    boolean record(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            @Nullable User actor,
            @Nullable Repository repository,
            ActivityTargetType targetType,
            Long targetId);

    /**
     * @see de.tum.cit.aet.hephaestus.work.activity.ActivityEventService#recordDeleted(Long, ActivityEventType, Instant, ActivityTargetType, Long)
     */
    boolean recordDeleted(
            Long workspaceId,
            ActivityEventType eventType,
            Instant occurredAt,
            ActivityTargetType targetType,
            Long targetId);
}
