package de.tum.cit.aet.hephaestus.integration.core.spi;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Which problem of a team review a team decision may cite, and which stored citation a reader may still read (ADR 0165,
 * ADR 0167), for a module that does not own reviews. Practices implements it on top of {@link ContentAudienceGuard},
 * which stays the only audience rule.
 *
 * <p>A problem is citable for a reader only when all of these hold: its result is linked to the team, is admissible as
 * proof and is not frozen by an active erasure, the problem has an identity, the review that recorded the result is an
 * item review (not a scan or a trial) that the team mentor or observations only sealed or closed, the reader may read
 * that review and that observation, and the version it observed is still available. Every other case reads the same, as not citable. Who may read follows the guard: a current member reads the
 * team's whole history, and the workspace's staff read it too. The caller decides who may write a decision.
 */
public interface TeamDecisionReferences {

    /** What a first decision about {@code problemId} records, or empty when the reader may not cite it now. */
    Optional<Citation> cite(long workspaceId, UUID teamId, UUID problemId, long accountId);

    /**
     * The stored citations among {@code refs} that the reader may read now, each through a problem that {@link #cite}
     * would accept now. A ref that is missing from the answer reads as unavailable.
     */
    Map<StoredRef, ReadableProblem> resolve(long workspaceId, UUID teamId, List<StoredRef> refs, long accountId);

    /** The version, practice and problem identity that a decision stores, and the team item of the version. */
    record Citation(long teamItemId, UUID versionId, long practiceId, String problemIdentity) {}

    /** A citation as a decision stores it. */
    record StoredRef(UUID versionId, long practiceId, String problemIdentity) {}

    /** The problem that a stored citation reads through now, with its summary. */
    record ReadableProblem(UUID problemId, String summary, long practiceId) {}
}
