package de.tum.cit.aet.hephaestus.reviews.proxy.dto;

import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

/**
 * What a read-only check of one submitted result found that a correction can answer. A check stores no result and
 * withholds nothing. {@code correctable} is true when the attempt grants this candidate a correction, or did before.
 * A follow-up is the last correction of an unsupported absence claim about an introduced problem.
 * Staging checks the result again.
 */
@NamedInterface(name = "admission", propagate = false)
public record ResultCheckResponseDTO(
        @NonNull String practiceSlug,
        boolean correctable,
        @NonNull List<Refusal> refusals) {
    public ResultCheckResponseDTO {
        refusals = List.copyOf(refusals);
    }

    public record Refusal(@NonNull String reason, @NonNull String message) {}
}
