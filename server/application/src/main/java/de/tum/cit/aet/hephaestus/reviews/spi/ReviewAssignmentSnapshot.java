package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import org.jspecify.annotations.Nullable;

public record ReviewAssignmentSnapshot(
        ReviewAssignmentId id,
        ItemRef item,
        ItemVersion version,
        @Nullable Long developerId,
        String practiceSlug,
        PinnedPractice practice) {}
