package de.tum.cit.aet.hephaestus.delivery.action;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The newest action of a lane, as its owner reads it to decide what the target needs next.
 *
 * @param rereading the action may have written and waits for its next attempt to read the provider back
 * @param expiresAt when the action, if it has not started, is no longer worth sending; the first write clears it, and a
 *     removal keeps it
 * @param wanted whether the action puts something at the provider or removes it
 * @param unproven a write may have reached the provider, and nobody knows whether it did
 * @param earlierWrite a write before the current attempt may have reached the provider
 * @param answerRepeated a second Slack post was allowed for this answer, even if the lane now holds a removal
 * @param receipt the provider's name for the effect of an action that ended {@link ActionState#DONE}
 */
public record LaneAction(
        UUID id,
        ActionKind kind,
        String idempotencyKey,
        ActionState state,
        int attempts,
        boolean rereading,
        Instant nextAttemptAt,
        @Nullable ActionStopReason stopReason,
        @Nullable Instant expiresAt,
        Instant createdAt,
        Instant updatedAt,
        Wanted wanted,
        boolean unproven,
        boolean earlierWrite,
        boolean answerRepeated,
        @Nullable String receipt) {}
