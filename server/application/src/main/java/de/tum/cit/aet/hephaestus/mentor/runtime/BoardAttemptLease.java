package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.time.Instant;
import java.util.UUID;

/** One claim of a project board's attempt: the epoch and token that every later step of its holder presents. */
public record BoardAttemptLease(
        ReviewScope.Board board,
        UUID attemptId,
        UUID requestId,
        int requestVersion,
        WorkClass workClass,
        long leaseEpoch,
        UUID leaseToken,
        Instant leasedUntil) {}
