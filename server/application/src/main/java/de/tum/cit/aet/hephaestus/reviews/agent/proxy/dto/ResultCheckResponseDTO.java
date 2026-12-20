package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import java.util.List;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

/**
 * What a read-only check of one submitted result found that a correction can answer. A check stores no result and
 * withholds nothing. {@code correctable} is true only for the first check of the practice in the attempt that found a
 * refusal: the runner gives the session one correction, and the staged result then goes through admission again.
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
