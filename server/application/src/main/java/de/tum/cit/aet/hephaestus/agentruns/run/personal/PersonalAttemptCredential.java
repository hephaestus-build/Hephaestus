package de.tum.cit.aet.hephaestus.agentruns.run.personal;

import java.util.UUID;

/** An opaque handle on one leased personal attempt and its frozen route; the attempt's key stays with the AI Mentor. */
public record PersonalAttemptCredential(
        long accountId, UUID attemptId, long leaseEpoch, UUID leaseToken, PersonalRoute route) {}
