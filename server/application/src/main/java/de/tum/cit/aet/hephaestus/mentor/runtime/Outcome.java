package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What the holder of a lease reports when it ends the attempt (R2 § 3). R2 stores no answer text. */
public sealed interface Outcome {
    /** A question was answered from {@code basis}. */
    record Answered(@Nullable BasisRef basis) implements Outcome {}

    /** The fixed pointer to the app was posted; it has no basis. */
    record Continued() implements Outcome {}

    /** The runner refused; § 2.3 maps the refusal to the attempt's and the request's end. */
    record Failed(Refusal refusal) implements Outcome {}

    /**
     * A sealed review was decided, with one code per outcome. {@code work} is the checked feedback for the work, which
     * the commit submits: what the composer wrote ({@code SUBMITTED}), or the drafts it withheld ({@code
     * NOTHING_TO_SAY}). {@code page} is the checked feedback for the person's practice page, on the same terms for the
     * advice outcome. Each is empty for every other outcome.
     */
    record Reviewed(ReviewDecision decision, List<FeedbackDraft> work, List<FeedbackDraft> page) implements Outcome {
        public Reviewed {
            work = List.copyOf(work);
            page = List.copyOf(page);
            if (!work.isEmpty() && !submits(decision.work()))
                throw new IllegalArgumentException("Only a submitted or quiet work outcome carries feedback");
            if (!page.isEmpty() && !submits(decision.advice()))
                throw new IllegalArgumentException("Only a submitted or quiet page outcome carries feedback");
        }

        /** Whether an outcome submits the feedback it carries. */
        static boolean submits(@Nullable ReviewOutcome outcome) {
            return outcome == ReviewOutcome.SUBMITTED || outcome == ReviewOutcome.NOTHING_TO_SAY;
        }

        /** A decision that submits nothing. */
        public Reviewed(ReviewDecision decision) {
            this(decision, List.of(), List.of());
        }
    }
}
