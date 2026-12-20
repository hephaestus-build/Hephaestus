package de.tum.cit.aet.hephaestus.agentruns.run.call;

import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Reads the attempt that a verified gateway credential names. */
public interface GatewayAttempts extends CallOwner {
    Claim claim(ProxyAttempt caller);

    sealed interface Claim {}

    /**
     * The caller's claim holds the attempt.
     *
     * @param admission the model that the attempt froze, as AI Models wrote it; null when it froze none
     */
    record Held(CallAttempt attempt, @Nullable JsonNode admission) implements Claim {}

    /** The attempt ended, or another claim holds it now. */
    record Ended() implements Claim {}

    /** No attempt of this id exists in the caller's workspace. */
    record Missing() implements Claim {}
}
