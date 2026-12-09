package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.List;

/**
 * Phase 1 of a person's erasure (MENTOR-RUNTIME-CONTRACT § Retract → Erasure ports): before the store steps, the
 * mentor asks to remove each of the person's Slack posts. Their own effects go, and those of the questions that they
 * asked a project team.
 */
public interface MentorEffectRetractions {
    /**
     * Writes one {@code RETRACT} with reason {@link RetractReason#ERASURE} for each Slack effect of the person that was
     * delivered or may have been, and withdraws each one that was never sent. A retention notice is retracted whatever
     * its outcome. Idempotent: a second call returns the same pairs and inserts nothing. It runs in its own
     * transactions. Each retract is dated when it is written, so one written after a lifted restore barrier runs; a
     * restore that repeats it repeats a delete, which is harmless.
     */
    List<RetractRef> retractForErasure(long accountId);
}
