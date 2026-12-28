package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.List;

public record ReviewAssignmentSnapshot(
        ReviewAssignmentId id,
        ItemRef item,
        ItemVersion version,
        List<Long> people,
        String practiceSlug,
        PinnedPractice practice) {}
