package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record CheckFeedQuery(
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable CheckOutcome outcome,
        @Nullable String itemKind,
        @Nullable Long itemId,
        @Nullable List<Severity> severities,
        boolean displayableOnly,
        CheckSort sort) {}
