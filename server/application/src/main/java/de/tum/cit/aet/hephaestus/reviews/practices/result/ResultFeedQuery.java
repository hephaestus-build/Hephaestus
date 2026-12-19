package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record ResultFeedQuery(
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable ResultOutcome outcome,
        @Nullable String itemKind,
        @Nullable Long itemId,
        @Nullable List<Severity> severities,
        boolean displayableOnly,
        ResultSort sort) {}
