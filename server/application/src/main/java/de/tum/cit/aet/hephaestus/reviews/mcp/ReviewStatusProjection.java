package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** One practice's status in a review, as {@code get_review} returns it, under ADR 0110 § Data contract. */
record ReviewStatusProjection(
        String slug,
        String status,
        @Nullable String reasonCode,
        @Nullable Integer listed,
        @Nullable Integer finished) {

    static final String SCHEMA = """
            {"type": "object", "required": ["slug", "status", "reasonCode", "listed", "finished"], "additionalProperties": false,
             "properties": {"slug": {"type": "string"}, "status": {"type": "string", "description": "RESULT_PENDING: finished, and the review did not accept its result yet"},
                            "listed": {"type": ["integer", "null"], "description": "Items the practice checks. This count is null for a personal review."},
                            "finished": {"type": ["integer", "null"], "description": "Listed items that are finished. This count is null when listed is null."},
                            "reasonCode": {"type": ["string", "null"], "description": "A stop, withheld or practice readiness reason code (ADR 0069 sense); for a DONE practice, the code of the candidate that Hephaestus refused"}}}
            """;

    static ReviewStatusProjection of(ReviewLivePracticeDTO practice) {
        return new ReviewStatusProjection(
                practice.slug(),
                practice.status().name(),
                code(practice.reason()),
                practice.listed(),
                practice.finished());
    }

    /** A candidate refusal is stored in lower case; the client reads every reason as an upper-case code. */
    private static @Nullable String code(@Nullable String reason) {
        return McpTool.code(
                reason != null && CandidateRefusal.isWireValue(reason) ? reason.toUpperCase(Locale.ROOT) : reason);
    }
}
