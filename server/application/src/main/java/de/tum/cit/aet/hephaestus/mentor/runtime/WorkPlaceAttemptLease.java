package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.time.Instant;
import java.util.UUID;

/**
 * One claim of a work place's attempt: the epoch and token that every later step of its holder presents.
 *
 * @param last whether no later claim follows, unless this one is given back
 */
public record WorkPlaceAttemptLease(
        ReviewScope.WorkPlace place,
        UUID attemptId,
        UUID requestId,
        int requestVersion,
        long leaseEpoch,
        UUID leaseToken,
        Instant leasedUntil,
        boolean last) {}
