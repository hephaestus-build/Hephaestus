package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The answer that a saved case expects for the work. Evaluation stores the expectations and answers this. */
@NamedInterface(name = "review", propagate = false)
public interface CaseCriteria {
    /** The criterion of the case, or empty when the case has no expectation about the work or more than one. */
    Optional<CalibrationTrials.Criterion> ofCase(long ws, UUID id);
}
