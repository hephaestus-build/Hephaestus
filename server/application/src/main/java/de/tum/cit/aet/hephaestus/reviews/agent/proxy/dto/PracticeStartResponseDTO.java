package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "admission", propagate = false)
public record PracticeStartResponseDTO(
        @NonNull String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean current) {}
