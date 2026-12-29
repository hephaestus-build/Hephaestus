package de.tum.cit.aet.hephaestus.mentor.feedback;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import org.jspecify.annotations.NonNull;

/** One piece counts once per practice in the week of its creation. Later results describe subsequent work. */
record PracticeFeedbackActivity(
        @NonNull String practiceSlug,
        @NonNull String practiceName,

        @NonNull @Schema(implementation = String.class, description = "Monday in UTC")
        LocalDate week,

        @NonNull Integer pieces,
        @NonNull Integer withheld,
        @NonNull Integer delivered,
        @NonNull Integer answered,
        @NonNull Integer addressed,
        @NonNull Integer disagree,
        @NonNull Integer met,
        @NonNull Integer notMet) {}
