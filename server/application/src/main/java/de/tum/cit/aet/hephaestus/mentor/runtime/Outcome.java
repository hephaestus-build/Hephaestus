package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import org.jspecify.annotations.Nullable;

/** What the holder of a lease reports when it ends the attempt (R2 § 3). R2 stores no answer text. */
public sealed interface Outcome {
    /** A question was answered from {@code basis}. */
    record Answered(@Nullable BasisRef basis) implements Outcome {}

    /** The fixed pointer to the app was posted; it has no basis. */
    record Continued() implements Outcome {}

    /** The runner refused; § 2.3 maps the refusal to the attempt's and the request's end. */
    record Failed(Refusal refusal) implements Outcome {}

    /** A sealed review was decided, with one code per outcome. */
    record Reviewed(ReviewDecision decision) implements Outcome {}
}
