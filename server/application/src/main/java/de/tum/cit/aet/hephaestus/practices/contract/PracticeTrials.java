package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What Practices needs to know about the trials of its versions. Only the server role has an implementation. */
public interface PracticeTrials {
    /**
     * @param ownTrialId the reader's newest standalone trial in this state, or null. A comparison links to its own
     *     trials while the reader has access to the case.
     */
    record Tried(PracticeTrialState state, @Nullable UUID ownTrialId) {}

    /**
     * Whether the question of each version was tried in its practice, whoever tried it, and whether a trial gave an
     * answer (ADR 0118, amendment of 2026-12-24). A trial of another version with the same question counts. The answer
     * stays after the trial's report expires. A version that the workspace lacks is absent.
     *
     * @param readerId the account that gets its own trial IDs
     */
    Map<Long, Tried> tried(long workspaceId, Set<Long> versionIds, long readerId);

    /** A tag for all trials of each draft across versions and requesters. Drafts without trials are absent. */
    Map<Long, String> trialTags(long workspaceId, Set<Long> practiceIds);
}
