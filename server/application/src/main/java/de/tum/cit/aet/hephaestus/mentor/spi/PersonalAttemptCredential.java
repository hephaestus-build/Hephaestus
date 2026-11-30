package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/** An opaque handle on one leased personal attempt and its frozen route; the attempt's key stays in {@code agent}. */
public record PersonalAttemptCredential(
        long accountId, UUID attemptId, long leaseEpoch, UUID leaseToken, PersonalRoute route) {}
