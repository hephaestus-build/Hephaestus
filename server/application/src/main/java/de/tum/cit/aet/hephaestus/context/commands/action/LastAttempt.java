package de.tum.cit.aet.hephaestus.context.commands.action;

import java.time.Instant;

/**
 * What the newest attempt of one {@link ActionKind} left behind.
 *
 * @param state {@code DONE} when the provider confirmed it, {@code UNCERTAIN} when it did not say, {@code ADMITTED} when
 *     the action waits for its next attempt, and otherwise an end without an effect
 * @param at when the action ended, or when it last went back to waiting
 * @param waitingForRetry the actions of the kind that wait after a failed attempt
 */
public record LastAttempt(ActionState state, Instant at, long waitingForRetry) {}
