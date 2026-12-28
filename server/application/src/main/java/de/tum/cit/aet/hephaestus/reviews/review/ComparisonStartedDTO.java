package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.springframework.modulith.NamedInterface;

/** The tests of a comparison, in the order of the requested versions. */
@NamedInterface(name = "review", propagate = false)
public record ComparisonStartedDTO(
        @NonNull UUID comparisonId, @NonNull List<UUID> reviewIds) {}
