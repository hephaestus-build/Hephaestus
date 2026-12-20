package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

/** A private staging receipt; staging creates no visible result or feedback. */
@NamedInterface(name = "admission", propagate = false)
public record StageResponseDTO(
        @NonNull String practiceSlug, @NonNull String digest) {}
