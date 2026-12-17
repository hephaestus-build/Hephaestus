package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.practices.spi.TeamGuidanceWrites;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A change of the team's lasting guidance on one practice of a sealed team review, from the same checked reply as the
 * seal post (TEAM-GUIDANCE § 3.2). The commit of the post writes it through {@link TeamGuidanceWrites}, from sealed
 * rows and current decisions only. The text is never logged.
 */
public sealed interface TeamGuidanceChange {
    long practiceId();

    /**
     * Writes or rewrites the guidance.
     *
     * @param seen the revision of the practice's guidance that the call read, or null when it read none; the commit
     *     writes nothing when another revision is current by then
     * @param sources the results and decisions that the text rests on, as the server derived them from the packet
     */
    record Revise(long practiceId, @Nullable UUID seen, String text, TeamGuidanceWrites.Sources sources)
            implements TeamGuidanceChange {
        @Override
        public String toString() {
            return "TeamGuidanceChange.Revise[practiceId=" + practiceId + "]";
        }
    }

    /** Retires the guidance that the call read, revision {@code seen}. */
    record Retire(long practiceId, UUID seen, TeamGuidanceWrites.RetireReason reason) implements TeamGuidanceChange {}

    /** A change that failed its check: it writes nothing, and the advice outcome says {@code TEXT_INVALID}. */
    record Invalid(long practiceId) implements TeamGuidanceChange {}
}
