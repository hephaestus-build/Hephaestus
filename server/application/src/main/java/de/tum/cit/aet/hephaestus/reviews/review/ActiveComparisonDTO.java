package de.tum.cit.aet.hephaestus.reviews.review;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

/** A saved comparison stays active until its last test ends. */
@NamedInterface(name = "review", propagate = false)
public record ActiveComparisonDTO(
        @NonNull UUID comparisonId,
        @NonNull Instant startedAt,
        @NonNull Boolean running) {}
