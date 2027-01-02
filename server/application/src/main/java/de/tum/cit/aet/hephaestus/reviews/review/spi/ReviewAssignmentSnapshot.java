package de.tum.cit.aet.hephaestus.reviews.review.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.List;

public record ReviewAssignmentSnapshot(
        ReviewAssignmentId id,
        ItemRef item,
        ItemVersion version,
        List<Long> people,
        String practiceSlug,
        PinnedPractice practice) {}
