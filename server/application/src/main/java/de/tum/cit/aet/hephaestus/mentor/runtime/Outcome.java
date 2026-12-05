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
     * the commit submits when the work outcome is {@code SUBMITTED}; it is empty for every other work outcome.
     */
    record Reviewed(ReviewDecision decision, List<FeedbackDraft> work) implements Outcome {
        public Reviewed {
            work = List.copyOf(work);
            if (!work.isEmpty() && decision.work() != ReviewOutcome.SUBMITTED)
                throw new IllegalArgumentException("Only a submitted work outcome carries feedback");
        }

        /** A decision that submits nothing for the work. */
        public Reviewed(ReviewDecision decision) {
            this(decision, List.of());
        }
    }
}
