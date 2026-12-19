package de.tum.cit.aet.hephaestus.reviews.practices.review.admission;

import de.tum.cit.aet.hephaestus.practices.PracticeQuestion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NonNull;

/** The answers that a guarded review of one practice kept, in the order of its questions. */
public record QuestionAnswersDTO(
        @NonNull String practiceSlug,

        @NonNull @Size(min = 1, max = PracticeQuestion.MAX_COUNT)
        List<@Valid QuestionAnswer> answers) {
    public QuestionAnswersDTO {
        Objects.requireNonNull(practiceSlug, "practiceSlug");
        if (!practiceSlug.matches("[a-z0-9][a-z0-9-]{0,63}"))
            throw new IllegalArgumentException("Invalid practice slug");
        answers = List.copyOf(answers);
    }
}
