package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A change of the team's lasting guidance on one practice of a sealed team review, from the same checked reply as the
 * seal post (TEAM-GUIDANCE § 3.2). The commit of the post writes it through {@link TeamGuidanceWrites}, from sealed
 * rows and current decisions only. The text is never logged.
 */
public sealed interface TeamGuidanceChange {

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

    /**
     * A change that failed its check: it writes nothing, and the advice outcome says {@code TEXT_INVALID}.
     *
     * @param practiceId the practice that the entry names, or null when it names none as an integer
     * @param shape where and how the entry breaks the tool's shape; set exactly when the reason is {@link Reason#SHAPE}
     *     or {@link Reason#UNKNOWN_VALUE}, which it refines
     */
    record Invalid(
            @Nullable Long practiceId,
            Reason reason,
            @Nullable ReplyShape shape) implements TeamGuidanceChange {

        public Invalid {
            boolean ofShape = reason == Reason.SHAPE || reason == Reason.UNKNOWN_VALUE;
            if (ofShape != (shape != null)) {
                throw new IllegalArgumentException("An invalid change has a shape exactly for SHAPE and UNKNOWN_VALUE");
            }
        }

        /** A change that has the tool's shape and failed a later check. */
        public Invalid(@Nullable Long practiceId, Reason reason) {
            this(practiceId, reason, null);
        }

        /** Why the check left the change out. A code for the metrics; the entry's text is never kept. */
        public enum Reason {
            /** The entry is no object, its fields are not the ones of its change, or a field has the wrong type. */
            SHAPE,
            /** The change, or the reason of a retire, is not one that the check knows. */
            UNKNOWN_VALUE,
            /** No observation of this review assessed the practice. */
            NOT_ASSESSED,
            /** An earlier entry of the reply already changes the practice. */
            DUPLICATE,
            /** The text is blank, too long, not storable, names a member or grades. */
            TEXT,
            /** The observations or decisions are not the practice's in this review, or none is of this review. */
            SOURCES,
            /** The review did not earn the retire's reason: it did not meet the practice, or the practice applies. */
            UNEARNED,
            /** The call read no guidance on the practice, so there is none to retire. */
            NOTHING_TO_RETIRE
        }
    }
}
