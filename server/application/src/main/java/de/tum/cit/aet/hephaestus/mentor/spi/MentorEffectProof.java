package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.Optional;
import java.util.UUID;

/** The runtime's proof of its effects, for the transport that writes them. Database only: the transport reads the provider
 * before, outside any transaction. */
public interface MentorEffectProof {
    /** The claimed effect's immutable route and current lease, read-only; empty when the effect is fenced. */
    Optional<ObservationTarget> observationTarget(EffectRef claimed);

    /**
     * What a restore check reads back for the effect, read-only and whatever its outcome; empty when the effect or a
     * retract's original is gone.
     */
    Optional<RestoreReadback> restoreReadback(EffectRef ref);

    /**
     * Whether the effect may render and write now, under the observation. It joins the caller's short, lock-capable
     * transaction and writes nothing: before render, and as the write fence's predicate inside {@code beginWrite}. There
     * it binds the stored owner and holds the guards of the request, the effect, the notice, the authority and the basis,
     * in that order before the action row, until the write marker commits. No provider work runs here.
     */
    Proof check(EffectRef ref, ProviderObservation observed);

    /** Locks the effect that the action carries, before the outbox locks the action to end it. It can be gone. */
    void holdAction(UUID actionId);

    /**
     * Records the terminal outcome of the outbox action that carried an effect, once, in the outbox's end transaction. The
     * action id is the key, so an expiry before the action ran settles too.
     */
    void settleAction(UUID actionId, EffectOutcome outcome);
}
