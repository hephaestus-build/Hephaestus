package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.About;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.RawCheckAccess;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What a read of checks needs to place, authorize and summarize a check, without its explanation, quotes or
 * problems: {@link ReviewCheck#facts()} of a full record, or a history read's row.
 *
 * @param sourceKinds the declared reads that the check rests on; null withholds the check, because one of them is
 *     not named
 */
@RawCheckAccess
@NamedInterface(name = "model", propagate = false)
public record CheckFacts(
        UUID id,
        long workspaceId,
        UUID reviewId,
        long practiceId,
        @Nullable Long practiceVersionId,
        long itemId,
        @Nullable String revision,
        About about,
        CheckOutcome outcome,
        @Nullable String summary,
        boolean migratedHistory,
        Instant recordedAt,
        boolean hasExplanation,
        @Nullable List<String> sourceKinds) {

    /** Whether the check was captured under the current contract and kept every part of its proof. */
    public boolean carriesCapturedProof() {
        return !migratedHistory && summary != null && hasExplanation;
    }

    /** Whether the check can be admitted as proof: captured proof that names the practice version and revision it judged. */
    public boolean isAdmissibleProof() {
        return carriesCapturedProof() && practiceVersionId != null && revision != null;
    }
}
