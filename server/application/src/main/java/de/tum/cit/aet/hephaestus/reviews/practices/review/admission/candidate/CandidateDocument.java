package de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate;

import static de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate.CandidateLimits.EXPLANATION_CHARS;
import static de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate.CandidateLimits.OPEN_QUESTIONS;
import static de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate.CandidateLimits.PROBLEMS;
import static de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate.CandidateLimits.RESULT_CITATIONS;
import static de.tum.cit.aet.hephaestus.reviews.practices.review.admission.candidate.CandidateLimits.SUMMARY_CHARS;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCoverage;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SearchWarrant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The untrusted wire value, bound once before validation and admission. */
@JsonInclude(JsonInclude.Include.NON_NULL)
record CandidateDocument(
        @JsonProperty(required = true) ResultOutcome outcome,

        @JsonProperty(required = true) @Size(min = 1, max = SUMMARY_CHARS) @Pattern(regexp = "[^\\r\\n]*")
        String summary,

        @JsonProperty(required = true) @Size(min = 1, max = EXPLANATION_CHARS)
        String explanation,

        @JsonProperty(required = true) @Size(max = RESULT_CITATIONS)
        List<@Valid EvidenceCitation> citations,

        @Nullable @Size(max = PROBLEMS) List<@Valid CandidateProblem> problems,
        @Nullable @Valid ResultExample example,
        @JsonProperty(required = true) @Valid Evidence evidence,
        @JsonProperty(required = true) @Valid ResultCoverage coverage) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Evidence(
            @Nullable @Valid SearchWarrant search,
            @Nullable @Valid InapplicabilityWarrant inapplicability,

            @Nullable @Size(min = 1, max = OPEN_QUESTIONS) List<@Valid OpenQuestion> openQuestions) {}
}
