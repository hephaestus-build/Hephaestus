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

    /** Deletes every trial of the practice, in the caller's transaction. Trials are all that refer to a draft. */
    void deleteAll(long workspaceId, long practiceId);
}
