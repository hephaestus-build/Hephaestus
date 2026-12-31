package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a read of results needs to place, authorize and summarize a result, without its explanation, quotes or
 * problems: {@link Result#facts()} of a full record, or a history read's row.
 *
 * @param sourceKinds the declared reads that the result rests on; null withholds the result, because one of them is
 *     not named
 */
@RawObservationAccess
@NamedInterface(name = "model", propagate = false)
public record ResultFacts(
        UUID id,
        long workspaceId,
        UUID reviewId,
        long practiceId,
        @Nullable Long practiceVersionId,
        long itemId,
        @Nullable String revision,
        About about,
        ResultOutcome outcome,
        @Nullable String summary,
        boolean migratedHistory,
        Instant recordedAt,
        boolean hasExplanation,
        @Nullable List<String> sourceKinds) {

    /** Whether the result was captured under the current contract and kept every part of its proof. */
    public boolean carriesCapturedProof() {
        return !migratedHistory && summary != null && hasExplanation;
    }

    /** Whether the result can be admitted as proof: captured proof that names the practice version and revision it judged. */
    public boolean isAdmissibleProof() {
        return carriesCapturedProof() && practiceVersionId != null && revision != null;
    }
}
