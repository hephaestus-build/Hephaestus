package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What Practices needs to know about the trials of its versions. Only the server role has an implementation. */
public interface PracticeTrials {
    /** @param ownTrialId the reader's latest finished trial; null when only another admin tried the version */
    record FinishedTrial(@Nullable UUID ownTrialId) {}

    /**
     * The versions that a trial completed, whoever ran it. A version without one is absent. The answer stays after the
     * trial's report expires.
     */
    Map<Long, FinishedTrial> finished(long workspaceId, Set<Long> versionIds, long readerId);

    /**
     * Whether a trial ran any of these versions to the end (ADR 0118 decision 5). A trial whose run produced a
     * candidate counts, also when admission refused that candidate. A trial that is still running, failed, or was
     * withheld before it produced a candidate tried nothing.
     */
    boolean ranToTheEnd(long workspaceId, Set<Long> versionIds);

    /** Deletes every trial of the practice, in the caller's transaction. Trials are all that refer to a draft. */
    void deleteAll(long workspaceId, long practiceId);
}
