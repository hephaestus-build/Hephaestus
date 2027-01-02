package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ProblemQueryFilter(
        @Nullable UUID checkId,
        @Nullable String path,
        @Nullable List<Severity> severities,
        boolean openOnly,
        ReviewListSort sort) {}
