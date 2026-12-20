package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "admission", propagate = false)
public record PracticeStartRequestDTO(
        @NonNull @NotBlank @Size(max = 100) String practiceSlug) {}
