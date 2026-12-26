package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Writes a project team's lasting guidance (ADR 0160, TEAM audience). Only the seal of a team review calls it, in the
 * seal's transaction, from sealed results and the team's current decisions, never from messages.
 *
 * <p>The caller holds, in this order: the workspace row {@code FOR SHARE}, the person-data copy fence, the team's locks,
 * the source versions {@code FOR SHARE} in id order, then the source results {@code FOR SHARE} in id order. A revise
 * then takes the team redaction lock in shared mode, the entry row {@code FOR UPDATE}, and writes its rows. A
 * {@link Receipt.Stale} or {@link Receipt.Refused} receipt writes nothing.
 */
public interface TeamGuidanceWrites {

    /** The entry's current version for {@code seenVersion}; empty when the team has no entry for the practice. */
    Optional<Prior> priorForTeam(long workspaceId, UUID teamId, long practiceId);

    /**
     * Writes the next revision with {@code text}, which the writer stores as given. A first entry takes {@code seenVersion
     * = 0}. A revise of a retired entry makes it current again. Supply the answer of the seal's single
     * {@link Results#holdForTeam} for all revisions and the post.
     */
    Receipt revise(long workspaceId, UUID teamId, long practiceId, String text, long seenVersion, HeldSources held);

    Receipt retire(long workspaceId, UUID teamId, long practiceId, RetireReason reason, long seenVersion);

    record Prior(UUID adviceId, long version, int latestNumber, UUID latestRevisionId) {}

    /** One revision's sources and the state of all results that the seal holds for the team. */
    record HeldSources(Sources sources, Map<UUID, Results.Held> results) {}

    /** The team results that the revision rests on, and the chain heads of the team decisions that it read. */
    record Sources(List<ResultSource> results, List<UUID> decisionRecordIds) {}

    /** A result of this team's link, of the entry's practice, with one of its problems or none, and its version. */
    record ResultSource(UUID resultId, @Nullable UUID problemId, UUID versionId) {}

    sealed interface Receipt {
        record Written(UUID adviceId, UUID latestRevisionId, long version) implements Receipt {}

        /** {@code seenVersion} is not current; nothing written. */
        record Stale(long currentVersion) implements Receipt {}

        /** Nothing written. */
        record Refused(Reason reason) implements Receipt {}
    }

    enum Reason {
        /** A source result is gone, marked incorrect or empty, its review has neither a seal nor a close, or its version ended or expired. */
        SOURCE_UNAVAILABLE,
        /** The revision names no result source. */
        NO_SOURCES,
        /**
         * A source is no result of this team's link and the entry's practice, names a problem of another result, or names
         * a version that its result did not observe.
         */
        NOT_A_TEAM_RESULT,
        /** A decision record is unknown, of another team, or superseded. */
        NOT_LATEST_DECISION,
        /** The team is removed, unknown, or of another workspace. */
        TEAM_GONE
    }

    enum RetireReason {
        RESOLVED,
        PRACTICE_CHANGED,
        NO_LONGER_APPLIES
    }
}
