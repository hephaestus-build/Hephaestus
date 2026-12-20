package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What the holder of a lease reports when it ends the attempt (R2 § 3). The outcome log keeps no answer text.
 * The commit stores the text in the person's place with the answer effect.
 */
public sealed interface Outcome {
    /**
     * A question was answered from {@code basis}. The text is checked here, before the commit, because PostgreSQL
     * refuses a NUL character: an insert that throws would roll the commit back and spend the request's attempts.
     */
    record Answered(@Nullable BasisRef basis, String text) implements Outcome {
        /** The most code points that one answer stores. */
        public static final int MAX_TEXT = 4_000;

        public Answered {
            if (text.isBlank()) throw new IllegalArgumentException("An answer has text");
            if (text.codePointCount(0, text.length()) > MAX_TEXT)
                throw new IllegalArgumentException("An answer has at most " + MAX_TEXT + " code points");
            if (!StorableText.isStorable(text)) throw new IllegalArgumentException("An answer has storable text");
        }

        /** A rejected commit can name the outcome in an exception. */
        @Override
        public String toString() {
            return "Answered[basis=" + basis + "]";
        }
    }

    /**
     * A member's question in a team review's discussion was answered with {@code post}, which rests on everything that
     * the call read. The commit writes it into the asked review's thread.
     */
    record TeamAnswered(TeamPost post) implements Outcome {}

    /** The fixed pointer to the app was posted; it has no basis. */
    record Continued() implements Outcome {}

    /** The runner refused; § 2.3 maps the refusal to the attempt's and the request's end. */
    record Failed(Refusal refusal) implements Outcome {}

    /**
     * A sealed review was decided, with one code per outcome. {@code work} is the checked feedback for the work, which
     * the commit submits: what the composer wrote ({@code SUBMITTED}), or the drafts it withheld ({@code
     * NOTHING_TO_SAY}). It is empty for every other work outcome.
     */
    record Reviewed(ReviewDecision decision, List<FeedbackDraft> work) implements Outcome {
        public Reviewed {
            work = List.copyOf(work);
            if (!work.isEmpty() && !submits(decision))
                throw new IllegalArgumentException("Only a submitted or quiet work outcome carries feedback");
        }

        /** Whether the decision's work outcome submits the feedback it carries. */
        static boolean submits(ReviewDecision decision) {
            return decision.work() == ReviewOutcome.SUBMITTED || decision.work() == ReviewOutcome.NOTHING_TO_SAY;
        }

        /** A decision that submits nothing for the work. */
        public Reviewed(ReviewDecision decision) {
            this(decision, List.of());
        }
    }

    /**
     * A team review's seal post, written in the commit's transaction with the decision, and the changes of the team's
     * guidance from the same reply, which the commit writes before the post.
     */
    record TeamReviewed(ReviewDecision decision, TeamPost post, List<TeamGuidanceChange> guidance) implements Outcome {
        public TeamReviewed {
            guidance = List.copyOf(guidance);
        }
    }
}
