package de.tum.cit.aet.hephaestus.practices.mcp;

import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewPracticeDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One practice's status in a review, as {@code get_review} returns it, under ADR 0110 § Data contract. */
record ReviewStatusProjection(
        String slug, String status, @Nullable String reasonCode) {

    static final String SCHEMA = """
            {"type": "object", "required": ["slug", "status", "reasonCode"], "additionalProperties": false,
             "properties": {"slug": {"type": "string"}, "status": {"type": "string"},
                            "reasonCode": {"type": ["string", "null"], "description": "A stop, withheld or practice readiness reason code (ADR 0069 sense); for a DONE practice, the code of the candidate that Hephaestus refused"}}}
            """;

    static ReviewStatusProjection of(ReviewPracticeDTO practice) {
        return new ReviewStatusProjection(
                practice.practiceSlug(), practice.status().name(), McpTrialCodes.withheldReason(practice.reason()));
    }

    static List<ReviewStatusProjection> all(List<ReviewPracticeDTO> practices) {
        return practices.stream().map(ReviewStatusProjection::of).toList();
    }
}
