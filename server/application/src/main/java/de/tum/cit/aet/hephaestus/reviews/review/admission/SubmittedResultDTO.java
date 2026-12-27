package de.tum.cit.aet.hephaestus.reviews.review.admission;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.spi.ReadReceipt;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** @param stepPath the step of the workflow package that gave the result; absent when no package ran */
public record SubmittedResultDTO(
        String practiceSlug,
        String itemId,
        String itemVersion,
        JsonNode candidate,
        List<ReadReceipt> readReceipts,
        // Absent without a package: a request without it keeps the digest it had before.
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String stepPath) {
    public SubmittedResultDTO {
        Objects.requireNonNull(practiceSlug, "practiceSlug");
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(itemVersion, "itemVersion");
        Objects.requireNonNull(candidate, "candidate");
        readReceipts = List.copyOf(readReceipts);
        if (!practiceSlug.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            throw new IllegalArgumentException("Invalid practice slug");
        }
        if (!itemId.matches("[1-9][0-9]*")) throw new IllegalArgumentException("Invalid item id");
        if (itemVersion.isBlank() || itemVersion.length() > 1024) {
            throw new IllegalArgumentException("Invalid item version");
        }
    }
}
