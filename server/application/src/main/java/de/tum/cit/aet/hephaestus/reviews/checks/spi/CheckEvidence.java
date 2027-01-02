package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
@RawCheckAccess
public record CheckEvidence(
        List<EvidenceCitation> citations,
        @Nullable SearchWarrant search,
        @Nullable InapplicabilityWarrant inapplicability,
        List<OpenQuestion> openQuestions) {
    public CheckEvidence {
        citations = List.copyOf(citations);
        openQuestions = List.copyOf(openQuestions);
    }
}
