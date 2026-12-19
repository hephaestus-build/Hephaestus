package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

/** Identity of the retained set to seal; candidates can only enter through per-practice staging. */
@NamedInterface(name = "admission", propagate = false)
public record SealResultsRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int contractVersion,
        @NonNull UUID reviewId,
        @NonNull UUID jobId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attempt) {
    public SealResultsRequestDTO {
        Objects.requireNonNull(reviewId, "reviewId");
        Objects.requireNonNull(jobId, "jobId");
        if (contractVersion != SandboxLayout.PRACTICE_CONTRACT_VERSION)
            throw new IllegalArgumentException("Unsupported practice script contract");
        if (attempt < 0) throw new IllegalArgumentException("Attempt must not be negative");
    }

    /** The seal that the server itself asks for. */
    public static SealResultsRequestDTO ofServer(UUID reviewId, UUID jobId, int attempt) {
        return new SealResultsRequestDTO(SandboxLayout.PRACTICE_CONTRACT_VERSION, reviewId, jobId, attempt);
    }
}
